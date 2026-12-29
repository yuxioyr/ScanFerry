package io.github.yuxioyr.scanferry;

import android.content.*;
import android.graphics.*;
import android.graphics.pdf.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.*;
import android.print.*;
import android.print.pdf.PrintedPdfDocument;
import java.io.*;
import java.util.*;

final class Pages {
    private final File dir;
    private final ContentResolver resolver;
    private int count;
    private long bytes;
    final ArrayList<File> items = new ArrayList<>();

    Pages(Context context) {
        resolver=context.getContentResolver();
        dir=new File(context.getFilesDir(),"pages");
        dir.mkdirs();
        File[] files=dir.listFiles();
        if(files==null) return;
        Arrays.sort(files);
        for(File file:files) {
            if(file.getName().endsWith(".jpg")) { items.add(file); bytes+=file.length(); count++; }
        }
    }

    String label(int i) {
        String suffix=items.get(i).getName();
        return "第 "+(i+1)+" 页"+(suffix.endsWith("A.jpg") ? " · 正面" : suffix.endsWith("B.jpg") ? " · 背面" : "");
    }

    void clear() throws IOException {
        for(int i=items.size()-1;i>=0;i--) {
            File file=items.get(i);
            long size=file.length();
            if(!file.delete() && file.exists()) throw new IOException("部分文件未能删除");
            items.remove(i);
            count--; bytes-=size;
        }
    }

    interface Added { void publish(File page); }

    static Bitmap decode(File file,int limit) throws IOException {
        BitmapFactory.Options opt=new BitmapFactory.Options();
        opt.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(file.getPath(),opt);
        int side=Math.max(opt.outWidth,opt.outHeight);
        if(opt.outWidth<=0 || opt.outHeight<=0) throw new IOException("图片损坏或格式不受支持");
        opt.inJustDecodeBounds=false;
        opt.inSampleSize=1;
        while(side/opt.inSampleSize>limit) opt.inSampleSize*=2;
        Bitmap image=BitmapFactory.decodeFile(file.getPath(),opt);
        if(image==null) throw new IOException("图片读取失败");
        return image;
    }

    static Bitmap rotated(Bitmap bitmap, int degrees) {
        if(degrees==0) return bitmap;
        Matrix m=new Matrix(); m.postRotate(degrees);
        Bitmap out=Bitmap.createBitmap(bitmap,0,0,bitmap.getWidth(),bitmap.getHeight(),m,true);
        if(out!=bitmap) bitmap.recycle();
        return out;
    }

    void addScan(File source,int number,boolean duplex,boolean flip,Added added) throws IOException {
        boolean back=duplex && number%2==0;
        String suffix=duplex ? (back ? "B" : "A") : "";
        if(back && flip) {
            Bitmap image=rotated(decode(source,5100),180);
            save(image,suffix,added);
        } else {
            // Verify a downsample before retaining the original JPEG.
            decode(source,500).recycle();
            commit(source,suffix,added);
        }
    }

    private void commit(File file,String suffix,Added added) throws IOException {
        if(count>=Escl.MAX_PAGES || bytes+file.length()>Escl.MAX_BYTES)
            throw new IOException("已达 500 页或 500 MB，请先导出并清空");
        File target=new File(dir,String.format(Locale.ROOT,"%05d%s.jpg",count+1,suffix));
        if(target.exists() || !file.renameTo(target)) throw new IOException("保存失败，请检查可用空间");
        count++;
        bytes+=target.length();
        added.publish(target);
    }

    private void save(Bitmap bmp,String suffix,Added added) throws IOException {
        File temp=new File(dir,"writing.tmp");
        try {
            try(OutputStream out=new FileOutputStream(temp)) {
                if(!bmp.compress(Bitmap.CompressFormat.JPEG,94,out)) throw new IOException("图片编码失败");
            }
            commit(temp,suffix,added);
        } finally { temp.delete(); bmp.recycle(); }
    }

    void importFile(Uri uri, File temp, Added added) throws Exception {
        try {
            try(InputStream in=resolver.openInputStream(uri); OutputStream out=new FileOutputStream(temp)) {
                if(in==null) throw new IOException("无法打开文件");
                byte[] buffer=new byte[65536];
                int n; long size=0;
                while((n=in.read(buffer))!=-1) {
                    if((size+=n)>Escl.MAX_BYTES) throw new IOException("文件超过 500 MB");
                    out.write(buffer,0,n);
                }
            }
            boolean pdf;
            try(DataInputStream stream=new DataInputStream(new FileInputStream(temp))) {
                pdf=stream.readInt()==0x25504446;
            }
            if(pdf) {
                try(PdfRenderer renderer=new PdfRenderer(ParcelFileDescriptor.open(temp,ParcelFileDescriptor.MODE_READ_ONLY))) {
                    for(int i=0;i<renderer.getPageCount();i++) {
                        if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                        try(PdfRenderer.Page page=renderer.openPage(i)) {
                            float ratio=2600f/Math.max(page.getWidth(),page.getHeight());
                            Bitmap img=Bitmap.createBitmap(Math.max(1,Math.round(page.getWidth()*ratio)),
                                Math.max(1,Math.round(page.getHeight()*ratio)),Bitmap.Config.ARGB_8888);
                            img.eraseColor(Color.WHITE);
                            page.render(img,null,null,PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                            save(img,"",added);
                        }
                    }
                }
            } else {
                int rotation=0;
                try {
                    int o=new ExifInterface(temp.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION,1);
                    rotation=o==6 ? 90 : o==8 ? 270 : o==3 ? 180 : 0;
                } catch(IOException ignored) {}
                Bitmap image=rotated(decode(temp,3600),rotation);
                if(image.hasAlpha()) {
                    Bitmap white=Bitmap.createBitmap(image.getWidth(),image.getHeight(),Bitmap.Config.ARGB_8888);
                    white.eraseColor(Color.WHITE);
                    new Canvas(white).drawBitmap(image,0,0,null);
                    image.recycle(); image=white;
                }
                save(image,"",added);
            }
        } finally { temp.delete(); }
    }

    static final class PrintJob extends PrintDocumentAdapter {
        final Context context;
        final File[] files;
        final Runnable done;
        PrintAttributes attributes;
        final Handler main=new Handler(Looper.getMainLooper());

        PrintJob(Context context,List<File> files,Runnable done) {
            this.context=context.getApplicationContext();
            this.files=files.toArray(new File[0]);
            this.done=done;
        }

        @Override public void onLayout(PrintAttributes old,PrintAttributes attrs,CancellationSignal cancel,
                                       LayoutResultCallback callback,Bundle extras) {
            if(cancel.isCanceled()) { callback.onLayoutCancelled(); return; }
            attributes=attrs;
            PrintDocumentInfo info=new PrintDocumentInfo.Builder("纸渡扫描件.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(files.length).build();
            callback.onLayoutFinished(info,!attrs.equals(old));
        }

        @Override public void onWrite(PageRange[] requested,ParcelFileDescriptor dest,CancellationSignal cancel,
                                      WriteResultCallback callback) {
            PrintAttributes attrs=attributes;
            new Thread(() -> {
                ArrayList<PageRange> written=new ArrayList<>();
                try(OutputStream out=new ParcelFileDescriptor.AutoCloseOutputStream(dest)) {
                    PrintedPdfDocument pdf=new PrintedPdfDocument(context,attrs);
                    try {
                    Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
                    for(int i=0;i<files.length && !cancel.isCanceled();i++) {
                        boolean include=false;
                        for(PageRange range:requested) if(i>=range.getStart() && i<=range.getEnd()) include=true;
                        if(!include) continue;
                        Bitmap img=decode(files[i],3508);
                        PdfDocument.Page page=pdf.startPage(i);
                        try {
                            Canvas canvas=page.getCanvas();
                            float w=page.getInfo().getContentRect().width(), h=page.getInfo().getContentRect().height();
                            canvas.translate(w/2,h/2);
                            if((img.getWidth()>img.getHeight())!=(w>h)) {
                                canvas.rotate(90);
                                float swap=w; w=h; h=swap;
                            }
                            float ratio=Math.min(w/img.getWidth(),h/img.getHeight());
                            float x=img.getWidth()*ratio/2, y=img.getHeight()*ratio/2;
                            canvas.drawBitmap(img,null,new RectF(-x,-y,x,y),paint);
                        } finally { pdf.finishPage(page); img.recycle(); }
                        written.add(new PageRange(i,i));
                    }
                    if(!cancel.isCanceled()) pdf.writeTo(out);
                    } finally { pdf.close(); }
                } catch(Exception | OutOfMemoryError e) {
                    main.post(() -> { if(cancel.isCanceled()) callback.onWriteCancelled();
                        else callback.onWriteFailed("打印生成失败，请减少页数后重试"); });
                    return;
                }
                main.post(() -> { if(cancel.isCanceled()) callback.onWriteCancelled();
                    else callback.onWriteFinished(written.toArray(new PageRange[0])); });
            },"pdf-writer").start();
        }
        @Override public void onFinish() { done.run(); }
    }
}

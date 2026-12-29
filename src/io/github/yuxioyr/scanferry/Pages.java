package io.github.yuxioyr.scanferry;
import static io.github.yuxioyr.scanferry.Lang.tr;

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
    // Writes run on the worker. The activity displays the last published snapshot.
    private Batch current;

    Pages(Context context) throws IOException {
        resolver=context.getContentResolver();
        dir=new File(context.getFilesDir(),"pages");
        current=Batch.load(dir);
    }

    Batch snapshot(){ return current; }
    Batch clear() throws IOException {return current=current.clear();}
    Batch move(int from,int to) throws IOException {return current=current.move(from,to);}
    Batch remove(int page,boolean whole) throws IOException {return current=current.remove(page,whole);}
    Batch confirm(Rescan scan) throws IOException {return current=scan.confirm(current);}

    Batch rotate(int page,boolean whole,int degrees) throws IOException {
        int sheet=current.sheet(page);
        List<File> replacement=new ArrayList<>(current.sheets.get(sheet));
        List<File> staged=new ArrayList<>();
        try {
            for(int i=0;i<replacement.size();i++) {
                if(!whole && current.first(sheet)+i!=page) continue;
                File src=replacement.get(i);
                File dest=encode(rotated(decode(src,5100),degrees),Batch.side(src));
                staged.add(dest);
                replacement.set(i,dest);
            }
            current=current.replace(sheet,replacement);
            staged.clear();
            return current;
        } finally {
            for(File f:staged) f.delete();
        }
    }

    interface Added { void publish(Batch batch); }

    static Bitmap decode(File file,int limit) throws IOException {
        BitmapFactory.Options opt=new BitmapFactory.Options();
        opt.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(file.getPath(),opt);
        int side=Math.max(opt.outWidth,opt.outHeight);
        if(opt.outWidth<=0 || opt.outHeight<=0) throw new IOException(tr("图片损坏或格式不受支持","Invalid or unsupported image"));
        opt.inJustDecodeBounds=false;
        opt.inMutable=true;
        opt.inSampleSize=1;
        while(side/opt.inSampleSize>limit) opt.inSampleSize*=2;
        Bitmap image=BitmapFactory.decodeFile(file.getPath(),opt);
        if(image==null) throw new IOException(tr("图片读取失败","Image read failed"));
        return image;
    }

    static Bitmap rotated(Bitmap bitmap, int degrees) {
        if(degrees==0) return bitmap;
        Matrix m=new Matrix(); m.postRotate(degrees);
        Bitmap out=Bitmap.createBitmap(bitmap,0,0,bitmap.getWidth(),bitmap.getHeight(),m,true);
        if(out!=bitmap) bitmap.recycle();
        return out;
    }

    File prepareScan(File source,String suffix,boolean flip,ScanOptions settings) throws IOException {
        boolean color=settings.tone==ScanOptions.Tone.COLOR;
        if(!settings.deskew && !settings.crop && color && !flip){
            decode(source,500).recycle();
            return current.stage(source,suffix);
        }
        Bitmap image=decode(source,5100);
        try {
            int width=image.getWidth(),height=image.getHeight();
            double ratio=Math.min(1,1100.0/Math.max(width,height));
            int w=Math.max(1,(int)Math.round(width*ratio)),h=Math.max(1,(int)Math.round(height*ratio));
            int[] pixels=new int[w*h];
            Bitmap small=Bitmap.createScaledBitmap(image,w,h,true);
            small.getPixels(pixels,0,w,0,0,w,h);
            if(small!=image) small.recycle();
            for(int i=0;i<pixels.length;i++) pixels[i]=PageFilter.gray(pixels[i]);
            PageFilter.Plan plan=PageFilter.analyse(pixels,w,h,settings.deskew,settings.crop);
            boolean crop=plan.left!=-(w+1)/2 || plan.top!=-(h+1)/2 ||
                plan.right!=(w+1)/2 || plan.bottom!=(h+1)/2;
            if(plan.degrees!=0 || crop){
                int outWidth=(int)Math.ceil((plan.right-plan.left)/ratio);
                int outHeight=(int)Math.ceil((plan.bottom-plan.top)/ratio);
                Bitmap result=Bitmap.createBitmap(outWidth,outHeight,Bitmap.Config.ARGB_8888);
                Canvas canvas=new Canvas(result);
                canvas.drawColor(Color.WHITE);
                if(flip) canvas.rotate(180,outWidth*.5f,outHeight*.5f);
                canvas.translate((float)(-plan.left/ratio),(float)(-plan.top/ratio));
                canvas.rotate((float)plan.degrees);
                canvas.drawBitmap(image,-width*.5f,-height*.5f,new Paint(Paint.FILTER_BITMAP_FLAG));
                image.recycle();image=result;
            } else if(flip) image=rotated(image,180);
            else if(color) return current.stage(source,suffix);
            if(!color){
                int cut=PageFilter.threshold(pixels);
                if(!image.isMutable()){
                    Bitmap copy=image.copy(Bitmap.Config.ARGB_8888,true);
                    image.recycle();image=copy;
                }
                int[] row=new int[image.getWidth()];
                for(int y=0;y<image.getHeight();y++){
                    image.getPixels(row,0,row.length,0,y,row.length,1);
                    PageFilter.convert(row,settings.tone,cut);
                    image.setPixels(row,0,row.length,0,y,row.length,1);
                }
            }
            return encode(image,suffix);
        } finally {if(image!=null && !image.isRecycled()) image.recycle();}
    }

    void addScan(File source,int number,ScanOptions settings,boolean flip,Added added) throws IOException {
        boolean back=settings.duplex && number%2==0;
        String suffix=settings.duplex ? (back ? "B" : "A") : "";
        append(prepareScan(source,suffix,back && flip,settings),added);
    }

    private void append(File file,Added added) throws IOException {
        try {current=current.append(file);}
        catch(IOException e){file.delete();throw e;}
        added.publish(current);
    }

    private File encode(Bitmap bmp,String suffix) throws IOException {
        File temp=new File(dir,"writing.tmp");
        try {
            try(OutputStream out=new FileOutputStream(temp)) {
                if(!bmp.compress(Bitmap.CompressFormat.JPEG,94,out)) throw new IOException(tr("图片编码失败","Image encoding failed"));
            }
            return current.stage(temp,suffix);
        } finally { temp.delete(); bmp.recycle(); }
    }

    void importFile(Uri uri, File temp, Added added) throws Exception {
        try {
            try(InputStream in=resolver.openInputStream(uri); OutputStream out=new FileOutputStream(temp)) {
                if(in==null) throw new IOException(tr("无法打开文件","Cannot open file"));
                byte[] buffer=new byte[65536];
                int n; long size=0;
                while((n=in.read(buffer))!=-1) {
                    if((size+=n)>Escl.MAX_BYTES) throw new IOException(tr("文件超过 500 MB","File exceeds 500 MB"));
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
                            append(encode(img,""),added);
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
                append(encode(image,""),added);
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
            PrintDocumentInfo info=new PrintDocumentInfo.Builder(tr("纸渡扫描件.pdf","ScanFerry.pdf"))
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
                        else callback.onWriteFailed(tr("打印生成失败，请减少页数后重试","Print failed. Try fewer pages")); });
                    return;
                }
                main.post(() -> { if(cancel.isCanceled()) callback.onWriteCancelled();
                    else callback.onWriteFinished(written.toArray(new PageRange[0])); });
            },"pdf-writer").start();
        }
        @Override public void onFinish() { done.run(); }
    }
}

package io.github.yuxioyr.scanferry;
import static io.github.yuxioyr.scanferry.Lang.tr;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.IntConsumer;

/** Write original JPEG streams directly, keeping memory independent of image resolution. */
final class ScanExport {
    private final OutputStream output;
    private final long[] offsets;
    private long position;

    private ScanExport(OutputStream destination,int count) {
        output=new BufferedOutputStream(destination,65536);
        offsets=new long[3+count*3];
    }

    static String filename(int index) {
        return String.format(Locale.ROOT,"scan-%04d.jpg",index+1);
    }

    static long copy(File page,OutputStream dest) throws IOException {
        long written=0;
        byte[] block=new byte[65536];
        try(InputStream in=new FileInputStream(page)) {
            for(int n;(n=in.read(block))!=-1;) {
                if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                dest.write(block,0,n);
                written+=n;
            }
        }
        if(written==0 || written!=page.length()) throw new IOException(tr("页面读取不完整","Incomplete page data"));
        return written;
    }

    private static int[] dimensions(File page) throws IOException {
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(page)))) {
            if(in.readUnsignedShort()!=0xffd8) throw new IOException(tr("页面不是 JPEG 图片","Expected a JPEG page"));
            for(;;) {
                if(in.readUnsignedByte()!=255) break;
                int marker;
                do {marker=in.readUnsignedByte();} while(marker==255);
                if(marker==0xda || marker==0xd9) break;
                int size=in.readUnsignedShort()-2;
                if(size<0) break;
                if(marker==0xc0 || marker==0xc1 || marker==0xc2) {
                    int bits=in.readUnsignedByte(),h=in.readUnsignedShort(),w=in.readUnsignedShort(),c=in.readUnsignedByte();
                    if(bits!=8 || w<1 || h<1 || (c!=1 && c!=3)) break;
                    return new int[]{w,h,c};
                }
                if(in.skipBytes(size)!=size) break;
            }
        }
        throw new IOException(tr("无法读取页面尺寸","Cannot read page dimensions"));
    }

    private void write(String text) throws IOException {
        byte[] data=text.getBytes(StandardCharsets.ISO_8859_1);
        output.write(data);
        position+=data.length;
    }

    private void obj(int id,String dict) throws IOException {
        offsets[id]=position;
        write(id+" 0 obj\n<< "+dict+" >>\n");
    }

    private void page(File file,int id,boolean a3) throws IOException {
        int[] d=dimensions(file);
        int w=d[0],h=d[1];
        double shortSide=(a3?297:210)*72/25.4,longSide=(a3?420:297)*72/25.4;
        double width=w>h?longSide:shortSide,height=w>h?shortSide:longSide;
        double ratio=Math.min(width/w,height/h);
        String box=String.format(Locale.ROOT,"[0 0 %.3f %.3f]",width,height);
        String content=String.format(Locale.ROOT,"q\n%.4f 0 0 %.4f %.4f %.4f cm\n/Im Do\nQ\n",
            w*ratio,h*ratio,(width-w*ratio)/2,(height-h*ratio)/2);
        obj(id,"/Type /Page /Parent 2 0 R /MediaBox "+box+" /Resources << /XObject << /Im "+
            (id+1)+" 0 R >> >> /Contents "+(id+2)+" 0 R");
        write("endobj\n");
        obj(id+1,"/Type /XObject /Subtype /Image /Width "+w+" /Height "+h+
            " /ColorSpace "+(d[2]==1?"/DeviceGray":"/DeviceRGB")+" /BitsPerComponent 8 /Filter /DCTDecode /Length "+file.length());
        write("stream\n");
        position+=copy(file,output);
        write("\nendstream\nendobj\n");
        obj(id+2,"/Length "+content.length());
        write("stream\n"+content+"endstream\nendobj\n");
    }

    static void pdf(File[] pages,OutputStream dest,boolean a3,IntConsumer progress) throws IOException {
        if(pages.length==0) throw new IOException(tr("没有可保存的页面","No pages to save"));
        ScanExport pdf=new ScanExport(dest,pages.length);
        pdf.write("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n");
        pdf.obj(1,"/Type /Catalog /Pages 2 0 R");
        pdf.write("endobj\n");
        StringBuilder kids=new StringBuilder();
        for(int i=0;i<pages.length;i++) kids.append(3+3*i).append(" 0 R ");
        pdf.obj(2,"/Type /Pages /Count "+pages.length+" /Kids ["+kids+"]");
        pdf.write("endobj\n");
        for(int i=0;i<pages.length;i++) {
            pdf.page(pages[i],3+3*i,a3);
            progress.accept(i+1);
        }
        long xref=pdf.position;
        pdf.write("xref\n0 "+pdf.offsets.length+"\n0000000000 65535 f \n");
        for(int i=1;i<pdf.offsets.length;i++) pdf.write(String.format(Locale.ROOT,"%010d 00000 n \n",pdf.offsets[i]));
        pdf.write("trailer\n<< /Size "+pdf.offsets.length+" /Root 1 0 R >>\nstartxref\n"+xref+"\n%%EOF\n");
        pdf.output.flush();
    }
}

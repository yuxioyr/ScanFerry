package io.github.yuxioyr.scanferry;

import java.awt.image.BufferedImage;
import java.awt.Color;
import java.awt.Graphics2D;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import javax.imageio.ImageIO;

public final class ExportChecks {
    static void check(boolean ok) { if(!ok) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        File dir=new File(args[0]);
        dir.mkdirs();
        File[] pages=new File[3];
        for(int i=0;i<3;i++) {
            BufferedImage img=new BufferedImage(i==1?300:200,i==1?200:300,
                i==2?BufferedImage.TYPE_BYTE_GRAY:BufferedImage.TYPE_INT_RGB);
            Graphics2D g=img.createGraphics();
            g.setColor(new Color[]{Color.RED,Color.BLUE,Color.GRAY}[i]);
            g.fillRect(0,0,img.getWidth(),img.getHeight());
            g.dispose();
            pages[i]=new File(dir,ScanExport.filename(i));
            check(ImageIO.write(img,"jpg",pages[i]));
            ByteArrayOutputStream copy=new ByteArrayOutputStream();
            ScanExport.copy(pages[i],copy);
            check(Arrays.equals(copy.toByteArray(),Files.readAllBytes(pages[i].toPath())));
        }
        for(boolean a3:new boolean[]{false,true}){
            File pdf=new File(dir,a3?"A3.pdf":"A4.pdf");
            int[] count={0};
            try(OutputStream out=new FileOutputStream(pdf)) {
                ScanExport.pdf(pages,out,a3,n->check(++count[0]==n));
            }
            check(count[0]==3);
            String data=new String(Files.readAllBytes(pdf.toPath()),StandardCharsets.ISO_8859_1);
            int offset=Integer.parseInt(data.split("startxref\n")[1].split("\n")[0]);
            check(data.startsWith("xref\n",offset));
            String[] entries=data.substring(offset).split("\n");
            for(int id=1;id<=11;id++) {
                int pos=Integer.parseInt(entries[id+2].substring(0,10));
                check(data.startsWith(id+" 0 obj\n",pos));
            }
        }
        File[] large=new File[500];
        Arrays.fill(large,pages[0]);
        try(OutputStream out=new FileOutputStream(new File(dir,"batch.pdf"))) {
            ScanExport.pdf(large,out,false,n->{});
        }
        System.out.println("JPG bytes, A3/A4, 500 pages, xref and sequence OK");
    }
}

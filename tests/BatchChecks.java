package io.github.yuxioyr.scanferry;

import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import static io.github.yuxioyr.scanferry.EsclChecks.*;

public final class BatchChecks {
    private static byte[] jpeg(int width) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width,20,BufferedImage.TYPE_INT_RGB),"jpg",out);
        return out.toByteArray();
    }
    private static File write(File dir,String name,int width) throws IOException {
        return Files.write(new File(dir,name).toPath(),jpeg(width)).toFile();
    }
    private static void order(Batch batch,int... widths) throws Exception {
        check(batch.items.size()==widths.length,"page count");
        ByteArrayOutputStream pdf=new ByteArrayOutputStream();
        ScanExport.pdf(batch.items.toArray(new File[0]),pdf,false,n->{});
        String output=pdf.toString("ISO-8859-1");
        int start=0;
        for(int i=0;i<widths.length;i++){
            File file=batch.items.get(i);
            check(ImageIO.read(file).getWidth()==widths[i],"page order "+i);
            int offset=output.indexOf(new String(Files.readAllBytes(file.toPath()),StandardCharsets.ISO_8859_1),start);
            check(offset>=start,"PDF order "+i);
            start=offset+1;
        }
    }
    public static void main(String[] args) throws Exception {
        File dir=Files.createTempDirectory("scanferry-batch").toFile();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        AtomicInteger count=new AtomicInteger(),limit=new AtomicInteger(2);
        server.createContext("/eSCL",e->{
            String path=e.getRequestURI().getPath();
            if(path.endsWith("ScannerCapabilities")) {
                send(e,200,("<ScannerCapabilities><AdfDuplexInputCaps/>"+
                    "<AdfSimplexInputCaps/></ScannerCapabilities>").getBytes(StandardCharsets.UTF_8));
            } else if(path.endsWith("/ScanJobs")){
                count.set(0);
                e.getResponseHeaders().add("Location","/eSCL/ScanJobs/1");
                send(e,201,new byte[0]);
            } else if(path.endsWith("/NextDocument")){
                int n=count.incrementAndGet();
                if(n>limit.get()) send(e,204,new byte[0]);
                else send(e,200,jpeg(80+n));
            } else send(e,200,new byte[0]);
        });
        server.start();
        try {
            String host="127.0.0.1:"+server.getAddress().getPort();
            File temp=new File(dir,"scan.tmp");
            write(dir,"00001A.jpg",11);write(dir,"00002B.jpg",12);
            write(dir,"00003.jpg",13);write(dir,"00004A.jpg",14);write(dir,"00005B.jpg",15);
            Batch original=Batch.load(dir);
            check(original.sheets.size()==3,"upgrade 1.1");
            Batch moved=original.move(2,0).move(1,2);
            order(moved,14,15,13,11,12);
            Batch batch=Batch.load(dir);
            check(batch.first(2)==3 && batch.sheet(4)==2,"restart");
            Escl client=new Escl(host);
            Rescan.Prepare prepare=(source,side,flip)->{
                check(flip==side.equals("B"),"back only");
                return batch.stage(source,side);
            };
            for(int n:new int[]{1,3}){
                limit.set(n);
                try(Rescan r=new Rescan(batch,2,true,prepare)){
                    denied(()->{client.scan(false,true,300,temp,r);r.confirm(batch);});
                }
                order(Batch.load(dir),14,15,13,11,12);
            }
            limit.set(2);
            try(Rescan r=new Rescan(batch,2,true,prepare)){
                Escl cancel=new Escl(host);
                denied(()->cancel.scan(false,true,300,temp,(f,n)->{r.receive(f,n);cancel.cancel();}));
            }
            try(Rescan r=new Rescan(batch,2,true,prepare)){
                client.scan(false,true,300,temp,r);
                check(r.preview().size()==2,"discard review");
            }
            check(dir.listFiles().length==6,"cancel cleanup");
            try(Rescan r=new Rescan(batch,2,true,prepare)){
                client.scan(false,true,300,temp,r);
                File blocker=new File(dir,"order.tmp");
                check(blocker.mkdir(),"block index");
                denied(()->r.confirm(batch));
                blocker.delete();
            }
            order(Batch.load(dir),14,15,13,11,12);
            Batch confirmed;
            try(Rescan r=new Rescan(batch,2,true,prepare)){
                client.scan(false,true,300,temp,r);
                confirmed=r.confirm(batch);
            }
            order(Batch.load(dir),14,15,13,81,82);
            check(!batch.items.get(3).exists() && !batch.items.get(4).exists(),"superseded files");
            limit.set(1);
            Batch prior=confirmed;
            try(Rescan r=new Rescan(prior,0,false,false,false,(f,side,flip)->prior.stage(f,side),1)){
                client.scan(false,false,300,temp,r);
                confirmed=r.confirm(confirmed);
                check(confirmed.sheets.get(0).size()==2,"flatbed keeps pair");
                order(Batch.load(dir),14,81,13,81,82);
            }
            Batch singles=confirmed.remove(1,false).remove(1,true).remove(1,false);
            check(singles.sheets.size()==2 && Batch.load(dir).sheets.size()==2,"unrelated sides stay separate");
            order(singles,14,82);
            limit.set(1);
            try(Rescan r=new Rescan(singles,1,true,(f,side,flip)->{
                check(!flip && side.equals("B"),"loose back uses simplex");return singles.stage(f,side);
            })){
                check(!r.duplex,"single side");
                client.scan(false,false,300,temp,r);
                order(r.confirm(singles),14,81);
            }
            Batch reset=Batch.load(dir).clear();
            Batch hundred=reset;
            for(int i=1;i<=100;i++)
                hundred=hundred.append(hundred.stage(write(dir,"add.tmp",i+20),i%2==1 ? "A" : "B"));
            final Batch stack=hundred;
            limit.set(2);
            try(Rescan r=new Rescan(stack,22,true,(f,s,b)->stack.stage(f,s))){
                client.scan(false,true,300,temp,r);
                Batch result=r.confirm(stack);
                check(result.sheets.size()==50 && result.items.size()==100,"50 duplex sheets");
                for(int i=0;i<100;i++) check(result.items.get(i).equals(stack.items.get(i))==(i!=44 && i!=45),"sheet 23");
            }
            Batch edited=Batch.load(dir);
            try(Rescan r=new Rescan(edited,22,true,true,true,(f,s,b)->edited.stage(f,s))){
                client.scan(false,true,300,temp,r);
                Batch inserted=r.confirm(edited);
                check(inserted.sheets.size()==51 && inserted.items.size()==102,"insert pair");
                for(int i=0;i<100;i++) check(inserted.items.get(i<44 ? i : i+2).equals(edited.items.get(i)),"insert order");
                check(Batch.load(dir).sheets.equals(inserted.sheets),"persist insertion");
                check(inserted.remove(44,true).sheets.equals(edited.sheets),"undo insertion");
            }
            limit.set(1);
            try(Rescan r=new Rescan(edited,50,true,false,false,(f,s,b)->edited.stage(f,s))){
                client.scan(false,false,300,temp,r);
                check(r.confirm(edited).items.size()==101,"insert simplex at end");
            }
            check(Batch.load(dir).clear().items.isEmpty(),"clear");
            File keep=write(dir,"00001.jpg",99);
            Files.write(new File(dir,"order.txt").toPath(),new byte[0]);
            denied(()->Batch.load(dir));
            check(keep.exists(),"incomplete index never purges files");
            System.out.println("Upgrade, duplex moves, PDF order, short/extra scans, cancel, discard, write failure, sheet 23 of 50 OK");
        } finally {
            server.stop(0);
            for(File f:dir.listFiles()) f.delete();
            dir.delete();
        }
    }
}

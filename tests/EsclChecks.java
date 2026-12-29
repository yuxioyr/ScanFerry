package io.github.yuxioyr.scanferry;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import org.w3c.dom.Element;

public class EsclChecks {
    static void check(boolean pass,String name) {
        if(!pass) throw new AssertionError(name);
    }
    interface Test {void run() throws Exception;}
    static void denied(Test t) throws Exception {
        try {t.run();throw new AssertionError("Unsupported operation accepted");}
        catch(IOException expected) {}
    }
    static void send(HttpExchange e,int code,byte[] data) throws IOException {
        e.sendResponseHeaders(code,data.length>0 ? data.length : -1);
        try(OutputStream out=e.getResponseBody()) { if(data.length>0) out.write(data); }
    }
    public static void main(String[] args) throws Exception {
        String xml="<s:ScannerCapabilities xmlns:s='urn:test'><s:AdfDuplexInputCaps>"+
            "<s:MaxWidth>3507</s:MaxWidth><s:MaxHeight>5102</s:MaxHeight>"+
            "<s:XResolution>300</s:XResolution><s:YResolution>300</s:YResolution>"+
            "<s:ColorMode>RGB24</s:ColorMode><s:DocumentFormat>image/jpeg</s:DocumentFormat>"+
            "</s:AdfDuplexInputCaps></s:ScannerCapabilities>";
        byte[] caps=xml.getBytes(StandardCharsets.UTF_8);
        Element device=Escl.parse(caps);
        denied(()->new Escl("8.8.8.8"));
        denied(()->new Escl("172.31.1.300"));
        denied(()->Escl.settings(device,false,false,300));
        denied(()->Escl.settings(device,false,true,600));
        denied(()->Escl.parse("<!DOCTYPE test><test/>".getBytes()));
        denied(()->Escl.settings(Escl.parse(xml.replace("3507","2480").getBytes()),true,true,300));
        if(args.length>0) {
            Element real=Escl.parse(Files.readAllBytes(Paths.get(args[0])));
            for(boolean a3:new boolean[]{false,true})
                for(boolean duplex:new boolean[]{false,true})
                    for(int dpi:new int[]{200,300}) {
                        Element req=Escl.parse(Escl.settings(real,a3,duplex,dpi).getBytes());
                        check(Escl.text(req,"Width").equals(a3?"3507":"2480"),"physical width");
                        check(Escl.text(req,"XOffset").equals(a3?"0":"513"),"center");
                        check(Escl.text(req,"Duplex").equals(""+duplex),"duplex");
                    }
            System.out.println("Verified 8 combinations on supplied capabilities");
        }
        if(args.length>1) {
            Element live=new Escl(args[1]).capabilities();
            Escl.settings(live,false,true,300);
            System.out.println("Read-only device capability check passed: "+Escl.text(live,"MakeAndModel"));
        }
        AtomicInteger pages=new AtomicInteger(),deleted=new AtomicInteger(),jobs=new AtomicInteger();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/eSCL",e->{
            String path=e.getRequestURI().getPath();
            byte[] empty=new byte[0];
            if(path.endsWith("/ScannerCapabilities")) send(e,200,caps);
            else if("DELETE".equals(e.getRequestMethod())) { deleted.incrementAndGet();send(e,200,empty); }
            else if(path.endsWith("/ScanJobs") && "POST".equals(e.getRequestMethod())) {
                String body=new String(e.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                if(!body.contains("<scan:Duplex>true") || !body.contains("image/jpeg")) {send(e,400,empty);return;}
                jobs.incrementAndGet(); pages.set(0);
                e.getResponseHeaders().add("Location","http://scanner.local/eSCL/ScanJobs/id-102");
                send(e,201,empty);
            } else if(path.endsWith("/id-102/NextDocument")) {
                int n=pages.incrementAndGet();
                if(n==1) send(e,503,empty);
                else if(n>3) send(e,404,empty);
                else {
                    ByteArrayOutputStream data=new ByteArrayOutputStream();
                    ImageIO.write(new BufferedImage(n*10,20,BufferedImage.TYPE_INT_RGB),"jpg",data);
                    send(e,200,data.toByteArray());
                }
            } else send(e,400,empty);
        });
        server.start();
        File temp=File.createTempFile("scanferry",".tmp");
        try {
            Escl client=new Escl("127.0.0.1:"+server.getAddress().getPort());
            denied(()->client.jobUrl("/eSCL/ScanJobs/../invalid"));
            AtomicInteger count=new AtomicInteger();
            client.scan(false,true,300,temp,(file,n)->{
                check(ImageIO.read(file).getWidth()==(n+1)*10,"JPEG order");
                count.incrementAndGet();
            });
            check(count.get()==2 && !temp.exists() && jobs.get()==1,"two sided scan");
            denied(()->client.scan(true,true,300,temp,(f,n)->client.cancel()));
            check(deleted.get()==1 && !temp.exists(),"cancel and cleanup");
            System.out.println("eSCL settings, job, JPEG order, busy retry, end and cancellation passed");
        } finally {server.stop(0);temp.delete();}
    }
}

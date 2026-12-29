package io.github.yuxioyr.scanferry;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import com.sun.net.httpserver.HttpServer;
import org.w3c.dom.Element;
import static io.github.yuxioyr.scanferry.EsclChecks.*;

public final class FeatureChecks {
    private static void filters(){
        int w=640,h=920;
        int[] g=new int[w*h];
        Arrays.fill(g,255);
        PageFilter.Plan blank=PageFilter.analyse(g,w,h,true,true);
        check(blank.degrees==0 && blank.right-blank.left==w && blank.bottom-blank.top==h,"keep blank");
        for(double angle:new double[]{-4.5,0,1.5,3.2}){
            Arrays.fill(g,249);
            for(int row=140;row<790;row+=33) for(int x=75;x<565;x++){
                int y=row+(int)Math.round((x-w/2)*Math.tan(Math.toRadians(angle)));
                if(x%11<7) for(int dy=0;dy<8;dy++) g[(y+dy)*w+x]=45;
            }
            PageFilter.Plan p=PageFilter.analyse(g,w,h,true,true);
            check(Math.abs(p.degrees+angle)<.25,"angle "+angle+" -> "+p.degrees);
            check(p.left< -242 && p.right>242 && p.right-p.left<580 && p.bottom-p.top<800,"content bounds");
            check(PageFilter.analyse(g,w,h,false,true).degrees==0,"crop without deskew");
            check(PageFilter.analyse(g,w,h,true,false).right>=w/2,"rotation preserves corners");
            for(int y=8;y<14;y++) for(int x=8;x<14;x++) g[y*w+x]=30;
            PageFilter.Plan marker=PageFilter.analyse(g,w,h,false,true);
            check(marker.left==-320 && marker.top==-460,"edge mark");
        }
        int[] rgb={0xffff0000,0xff00ff00,0xff0000ff,0xff000000,0xffffffff};
        PageFilter.convert(rgb,ScanOptions.Tone.GRAY,0);
        for(int c:rgb) check((c&255)==(c>>8&255) && (c&255)==(c>>16&255),"gray");
        PageFilter.convert(rgb,ScanOptions.Tone.BW,PageFilter.threshold(g));
        for(int c:rgb) check(c==-1 || c==0xff000000,"black or white");
        check(rgb[3]!=rgb[4],"contrast");
        System.out.println("Deskew -4.5 to +3.2, crop, blank, edge mark, grayscale and B&W passed");
    }

    static void attr(DataOutputStream out,int tag,String key,Object data) throws IOException {
        out.writeByte(tag);out.writeShort(key.length());out.writeBytes(key);
        if(data instanceof Integer){out.writeShort(4);out.writeInt((Integer)data);}
        else {byte[] b=data.toString().getBytes(StandardCharsets.UTF_8);out.writeShort(b.length);out.write(b);}
    }
    static byte[] response(int kind) throws IOException {
        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        DataOutputStream out=new DataOutputStream(buf);
        out.writeShort(0x0101);out.writeShort(0);out.writeInt(1);out.writeByte(1);
        attr(out,0x47,"attributes-charset","utf-8");
        out.writeByte(4);
        attr(out,0x23,"printer-state",3);attr(out,0x21,"queued-job-count",2);
        attr(out,0x44,"printer-state-reasons","toner-low-warning");
        if(kind==1){
            attr(out,0x42,"marker-names","Black");attr(out,0x42,"","Cyan");attr(out,0x42,"","Yellow");
            attr(out,0x21,"marker-levels",62);attr(out,0x21,"",0);attr(out,0x21,"",-2);
        } else if(kind==2){
            attr(out,0x30,"printer-supply","index=1;type=toner;maxcapacity=4000;level=1280;");
            attr(out,0x30,"","index=2;type=ink;unit=percent;level=18;");
        }
        out.writeByte(3);return buf.toByteArray();
    }

    static void testServer() throws Exception {
        AtomicInteger scans=new AtomicInteger(),requests=new AtomicInteger();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        String caps="<ScannerCapabilities><PlatenInputCaps><MaxWidth>3507</MaxWidth></PlatenInputCaps></ScannerCapabilities>";
        server.createContext("/ipp/print",e->{
            byte[] body=e.getRequestBody().readAllBytes();
            boolean ok=body[2]==0 && body[3]==11 && new String(body,StandardCharsets.UTF_8).contains("marker-levels");
            send(e,ok?200:400,response(1));
        });
        server.createContext("/eSCL",e->{
            String path=e.getRequestURI().getPath();
            if(path.endsWith("/ScannerCapabilities")) send(e,200,caps.getBytes(StandardCharsets.UTF_8));
            else if(path.endsWith("/ScanJobs")){
                String body=new String(e.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                requests.incrementAndGet();
                if(body.contains("BlackAndWhite1"))send(e,415,new byte[0]);
                else if(body.contains(">Platen<") && !body.contains(":Duplex") &&
                    body.contains("<pwg:XOffset>0<") && body.contains(">Grayscale8<")){
                    e.getResponseHeaders().add("Location","/eSCL/ScanJobs/test");
                    send(e,201,new byte[0]);
                } else send(e,400,new byte[0]);
            } else if(path.endsWith("/NextDocument"))
                send(e,scans.incrementAndGet()==1?200:404,new byte[]{-1,-40,-1,-39});
            else send(e,404,new byte[0]);
        });
        server.start();
        try {
            String host="127.0.0.1:"+server.getAddress().getPort();
            PrinterStatus p=new PrinterStatus(host);
            p.query();
            check("3".equals(p.get("printer-state",0)) && "2".equals(p.get("queued-job-count",0)),"IPP state");
            List<PrinterStatus.Supply> s=p.supplies();
            check(s.size()==3 && s.get(0).percent==62 && s.get(1).percent==0 && s.get(2).percent==-1,"supplies");
            p.parse(response(2));
            check(p.supplies().get(0).percent==32 && p.supplies().get(1).percent==18,"printer-supply");
            p.parse(response(0));check(p.supplies().isEmpty(),"no markers");
            denied(()->p.parse(new byte[]{1,1}));
            denied(()->new PrinterStatus("8.8.8.8"));
            denied(()->new PrinterStatus("127.0.0.1/../admin"));
            Escl client=new Escl(host);
            ScanOptions settings=new ScanOptions(false,true,true,300,ScanOptions.Tone.BW,true,true);
            check(!settings.duplex,"flatbed one side");
            File temp=File.createTempFile("platen",".jpg");
            client.scan(settings,temp,(file,n)->check(n==1,"one image"));
            check(requests.get()==2 && scans.get()==1 && !temp.exists(),"fallback before job only");
            Element rgb=Escl.parse(caps.replace("<MaxWidth>","<ColorMode>RGB24</ColorMode><MaxWidth>").getBytes());
            check(Escl.settings(rgb,settings).contains(">RGB24<"),"local conversion fallback");
            denied(()->Escl.settings(rgb,false,true,300));
            System.out.println("IPP state, supplies, zero/unknown/unavailable, flatbed and 415 fallback passed");
        } finally {server.stop(0);}
    }

    public static void main(String[] args) throws Exception {
        Lang.select("zh");check(Lang.tr("中","EN").equals("中"),"Chinese");
        Lang.select("en");check(Lang.tr("中","EN").equals("EN"),"English");
        filters();testServer();
        if(args.length>0){
            Element device=Escl.parse(Files.readAllBytes(Paths.get(args[0])));
            for(boolean a3:new boolean[]{false,true}) for(int mode=0;mode<3;mode++)
                for(int dpi:new int[]{200,300}) for(ScanOptions.Tone tone:ScanOptions.Tone.values()){
                    ScanOptions settings=new ScanOptions(a3,mode==2,mode==1,dpi,tone,false,false);
                    Element req=Escl.parse(Escl.settings(device,settings).getBytes(StandardCharsets.UTF_8));
                    check(Escl.text(req,"InputSource").equals(mode==2?"Platen":"Feeder"),"source");
                    check(Escl.text(req,"ColorMode").equals(settings.modes()[0]),"native mode");
                    check(Escl.text(req,"XOffset").equals(mode==2 || a3 ? "0":"513"),"placement");
                }
            System.out.println("36 Ricoh profile combinations passed");
        }
    }
}

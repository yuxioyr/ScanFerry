package io.github.yuxioyr.scanferry;
import static io.github.yuxioyr.scanferry.Lang.tr;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;
import org.xml.sax.InputSource;

/** HTTP eSCL for trusted LAN scanners. The device address is never a general-purpose URL. */
final class Escl {
    static final int MAX_PAGES = 500;
    static final long MAX_BYTES = 500L * 1024 * 1024;
    final String base;
    private volatile boolean cancelled;
    private volatile HttpURLConnection current;

    Escl(String address) throws IOException {
        String[] parts = address.trim().split(":", -1);
        if (parts.length > 2 || !parts[0].matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") ||
            (parts.length == 2 && !parts[1].matches("[0-9]{1,5}")))
            throw new IOException(tr("请输入局域网 IPv4 地址，可加端口号","Enter a local IPv4 address with optional port"));
        String[] octets = parts[0].split("\\.");
        byte[] bytes = new byte[4];
        for (int i=0;i<4;i++) {
            int n = Integer.parseInt(octets[i]);
            if (n>255) throw new IOException(tr("IP 地址无效","Invalid IP address"));
            bytes[i]=(byte)n;
        }
        InetAddress ip=InetAddress.getByAddress(bytes);
        int port=parts.length==2 ? Integer.parseInt(parts[1]) : 80;
        if (port<1 || port>65535 || !(ip.isSiteLocalAddress() || ip.isLinkLocalAddress() || ip.isLoopbackAddress()))
            throw new IOException(tr("仅支持局域网扫描仪，请检查地址和端口","Local scanners only. Check address and port"));
        base="http://"+ip.getHostAddress()+(port==80 ? "" : ":"+port)+"/eSCL";
    }

    static String text(Element root, String tag) {
        Element e=(Element)root.getElementsByTagNameNS("*",tag).item(0);
        return e==null ? "" : e.getTextContent().trim();
    }

    static boolean allows(Element root,String tag,String value) {
        NodeList list=root.getElementsByTagNameNS("*",tag);
        for(int i=0;i<list.getLength();i++)
            if(value.equalsIgnoreCase(list.item(i).getTextContent().trim())) return true;
        return list.getLength()==0;
    }

    static Element parse(byte[] bytes) throws Exception {
        String xml=new String(bytes,StandardCharsets.UTF_8).replaceFirst("^\uFEFF","");
        if(xml.contains("<!DOCTYPE") || xml.contains("<!ENTITY") || xml.indexOf(0)>=0)
            throw new IOException(tr("扫描仪响应格式无效","Invalid scanner response"));
        DocumentBuilderFactory f=DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setExpandEntityReferences(false);
        return f.newDocumentBuilder().parse(new InputSource(new StringReader(xml))).getDocumentElement();
    }

    static int dimension(Element caps,String tag,int desired) throws IOException {
        String value=text(caps,tag);
        int limit=value.matches("[0-9]{1,6}") ? Integer.parseInt(value) : desired;
        if(limit+2<desired) throw new IOException(tr("设备不支持所选纸张尺寸，请更改纸张","Choose a supported paper size"));
        return Math.min(limit,desired);
    }

    static String settings(Element device,boolean a3,boolean duplex,int dpi) throws IOException {
        return settings(device,new ScanOptions(a3,false,duplex,dpi,ScanOptions.Tone.COLOR,false,false));
    }

    static String settings(Element device,ScanOptions options) throws IOException {
        return settings(device,options,0);
    }

    private static String settings(Element device,ScanOptions options,int start) throws IOException {
        boolean a3=options.a3,duplex=options.duplex;
        int dpi=options.dpi;
        String input=options.platen ? "PlatenInputCaps" : duplex ? "AdfDuplexInputCaps" : "AdfSimplexInputCaps";
        Element caps=(Element)device.getElementsByTagNameNS("*",input).item(0);
        if(caps==null && options.platen) throw new IOException(tr("设备不支持玻璃平台，请选择进纸器","Flatbed unavailable. Select feeder"));
        if(caps==null) throw new IOException(duplex ? tr("设备不支持双面进纸，请切换单面","Duplex feeder unavailable. Select one side") : tr("设备不支持单面进纸器","No simplex feeder available"));
        int width=dimension(caps,"MaxWidth",a3 ? 3508 : 2480);
        int height=dimension(caps,"MaxHeight",a3 ? 4961 : 3508);
        if(!allows(caps,"XResolution",""+dpi) || !allows(caps,"YResolution",""+dpi))
            throw new IOException(tr("设备不支持 ","Device does not support ")+dpi+tr(" dpi，请切换分辨率"," dpi. Change resolution"));
        String color=null;
        String[] modes=options.modes();
        NodeList profiles=caps.getElementsByTagNameNS("*","SettingProfile");
        for(int i=start;i<modes.length && color==null;i++){
            for(int j=0;j<Math.max(1,profiles.getLength());j++){
                Element profile=profiles.getLength()==0 ? caps : (Element)profiles.item(j);
                String format=profile.getElementsByTagNameNS("*","DocumentFormat").getLength()>0
                    ? "DocumentFormat" : "DocumentFormatExt";
                if(allows(profile,"ColorMode",modes[i]) && allows(profile,format,"image/jpeg") &&
                    allows(profile,"XResolution",""+dpi) && allows(profile,"YResolution",""+dpi)){
                    color=modes[i];break;
                }
            }
        }
        if(color==null) throw new IOException(tr("当前来源不支持所选颜色或 JPEG 格式，请调整扫描设置","This source does not support the selected mode with JPEG. Check settings"));
        int max=text(caps,"MaxWidth").matches("[0-9]{1,6}") ? Integer.parseInt(text(caps,"MaxWidth")) : width;
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"+
            "<scan:ScanSettings xmlns:scan=\"http://schemas.hp.com/imaging/escl/2011/05/03\" xmlns:pwg=\"http://www.pwg.org/schemas/2010/12/sm\">"+
            "<pwg:Version>2.0</pwg:Version><scan:Intent>TextAndGraphic</scan:Intent>"+
            "<pwg:ScanRegions pwg:MustHonor=\"true\"><pwg:ScanRegion><pwg:Height>"+height+"</pwg:Height>"+
            "<pwg:ContentRegionUnits>escl:ThreeHundredthsOfInches</pwg:ContentRegionUnits>"+
            "<pwg:Width>"+width+"</pwg:Width><pwg:XOffset>"+(options.platen ? 0 : (max-width)/2)+"</pwg:XOffset>"+
            "<pwg:YOffset>0</pwg:YOffset></pwg:ScanRegion></pwg:ScanRegions>"+
            (options.platen ? "<pwg:InputSource>Platen</pwg:InputSource>" :
                "<pwg:InputSource>Feeder</pwg:InputSource><scan:Duplex>"+duplex+"</scan:Duplex>")+
            "<scan:ColorMode>"+color+"</scan:ColorMode><scan:XResolution>"+dpi+"</scan:XResolution>"+
            "<scan:YResolution>"+dpi+"</scan:YResolution><pwg:DocumentFormat>image/jpeg</pwg:DocumentFormat></scan:ScanSettings>";
    }

    private void check() throws IOException {
        if(cancelled) throw new InterruptedIOException(tr("已停止扫描","Scan stopped"));
    }

    void cancel() {
        cancelled=true;
        HttpURLConnection active=current;
        if(active!=null) new Thread(active::disconnect).start();
    }

    private HttpURLConnection open(String url,String method) throws IOException {
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(4500);
        c.setReadTimeout(url.endsWith("/NextDocument") ? 90000 : 10000);
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setRequestMethod(method);
        if(!"DELETE".equals(method)) { current=c; check(); }
        return c;
    }

    static IOException failure(int code) {
        String msg;
        switch(code) {
            case 401: case 403: msg=tr("设备拒绝访问，请检查扫描权限","Access denied. Check scan permissions"); break;
            case 409: case 503: msg=tr("扫描仪忙或进纸器缺纸，请检查设备","Scanner busy or feeder empty. Check the device"); break;
            case 400: case 415: msg=tr("设备不接受当前扫描设置","Scanner rejected these settings"); break;
            case 404: msg=tr("未找到 eSCL 服务或进纸器无纸","eSCL unavailable or feeder empty"); break;
            case 410: msg=tr("扫描任务被设备取消","Device cancelled the job"); break;
            default: msg=tr("扫描仪响应异常","Unexpected scanner response");
        }
        return new IOException(msg+" ("+code+")");
    }

    private long copy(InputStream in,OutputStream out,long limit) throws IOException {
        byte[] buf=new byte[65536];
        long total=0;
        int n;
        while((n=in.read(buf))!=-1) {
            check();
            if((total+=n)>limit) throw new IOException(tr("文件过大，请降低分辨率或分批处理","File too large. Reduce resolution or batch size"));
            out.write(buf,0,n);
        }
        return total;
    }

    Element capabilities() throws Exception {
        HttpURLConnection c=open(base+"/ScannerCapabilities","GET");
        try {
            if(c.getResponseCode()!=200) throw failure(c.getResponseCode());
            ByteArrayOutputStream buf=new ByteArrayOutputStream();
            try(InputStream in=c.getInputStream()) { copy(in,buf,2097152); }
            Element root=parse(buf.toByteArray());
            if(!"ScannerCapabilities".equals(root.getLocalName())) throw new IOException(tr("不是 eSCL 扫描仪","Not an eSCL scanner"));
            return root;
        } finally { c.disconnect(); }
    }

    String jobUrl(String location) throws IOException {
        if(location==null) throw new IOException(tr("扫描仪未返回任务地址","Scanner did not return a job URL"));
        String path=new URL(new URL(base+"/ScanJobs/"),location).getPath();
        // Some devices advertise a hostname instead of the discovered IP. Never follow it.
        if(!path.matches("/eSCL/ScanJobs/[a-zA-Z0-9_~.-]+/?") ||
            path.matches(".*/\\.{1,2}/?")) throw new IOException(tr("扫描仪返回了无效任务编号","Invalid job ID"));
        return base+path.substring("/eSCL".length()).replaceFirst("/$","");
    }

    private String create(String xml) throws IOException {
        check();
        HttpURLConnection c=open(base+"/ScanJobs","POST");
        try {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type","text/xml; charset=utf-8");
            byte[] data=xml.getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(data.length);
            try(OutputStream out=c.getOutputStream()) { out.write(data); }
            int code=c.getResponseCode();
            if(code==400 || code==415) return null;
            if(code!=201) throw failure(code);
            return jobUrl(c.getHeaderField("Location"));
        } finally { c.disconnect(); }
    }

    interface Receiver { void receive(File temp,int number) throws Exception; }

    void scan(boolean a3,boolean duplex,int dpi,File temp,Receiver receiver) throws Exception {
        scan(new ScanOptions(a3,false,duplex,dpi,ScanOptions.Tone.COLOR,false,false),temp,receiver);
    }

    private String start(ScanOptions options) throws Exception {
        Element caps=capabilities();
        String previous=null;
        for(int i=0;i<options.modes().length;i++){
            String xml=settings(caps,options,i);
            if(xml.equals(previous)) continue;
            String job=create(xml);
            if(job!=null) return job;
            // Only retry explicit settings rejections before the device has created a job.
            previous=xml;
        }
        throw failure(400);
    }

    void scan(ScanOptions options,File temp,Receiver receiver) throws Exception {
        String job=start(options);
        boolean complete=false;
        try {
            long total=0;
            int count=0;
            for(int retry=0;;) {
                check();
                HttpURLConnection c=open(job+"/NextDocument","GET");
                try {
                    int code=c.getResponseCode();
                    if((code==404 || code==204) && count>0) { complete=true; return; }
                    if(code==503 && retry++<5) { Thread.sleep(900); continue; }
                    if(code!=200) throw failure(code);
                    if(count>=MAX_PAGES) throw new IOException(tr("已达 500 页，请分批扫描","500 pages reached. Split this batch"));
                    retry=0;
                    try(InputStream in=new BufferedInputStream(c.getInputStream());
                        OutputStream out=new FileOutputStream(temp)) {
                        in.mark(4);
                        if(in.read()!=255 || in.read()!=216) throw new IOException(tr("设备未返回 JPEG 页面","Scanner did not return JPEG data"));
                        in.reset();
                        total+=copy(in,out,Math.min(48L*1024*1024,MAX_BYTES-total));
                    }
                    check();
                    receiver.receive(temp,++count);
                    if(options.platen) {complete=true;return;}
                } finally { c.disconnect(); }
            }
        } finally {
            temp.delete();
            if(!complete) {
                try {
                    HttpURLConnection end=open(job,"DELETE");
                    try { end.getResponseCode(); } finally { end.disconnect(); }
                } catch(IOException ignored) {}
            }
        }
    }
}

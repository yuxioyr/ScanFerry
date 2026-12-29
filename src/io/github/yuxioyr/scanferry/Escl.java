package io.github.yuxioyr.scanferry;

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
            throw new IOException("请输入局域网 IPv4 地址，可加端口号");
        String[] octets = parts[0].split("\\.");
        byte[] bytes = new byte[4];
        for (int i=0;i<4;i++) {
            int n = Integer.parseInt(octets[i]);
            if (n>255) throw new IOException("IP 地址无效");
            bytes[i]=(byte)n;
        }
        InetAddress ip=InetAddress.getByAddress(bytes);
        int port=parts.length==2 ? Integer.parseInt(parts[1]) : 80;
        if (port<1 || port>65535 || !(ip.isSiteLocalAddress() || ip.isLinkLocalAddress() || ip.isLoopbackAddress()))
            throw new IOException("仅支持局域网扫描仪，请检查地址和端口");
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
            throw new IOException("扫描仪响应格式无效");
        DocumentBuilderFactory f=DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setExpandEntityReferences(false);
        return f.newDocumentBuilder().parse(new InputSource(new StringReader(xml))).getDocumentElement();
    }

    static int dimension(Element caps,String tag,int desired) throws IOException {
        String value=text(caps,tag);
        int limit=value.matches("[0-9]{1,6}") ? Integer.parseInt(value) : desired;
        if(limit+2<desired) throw new IOException("设备不支持所选纸张尺寸，请更改纸张");
        return Math.min(limit,desired);
    }

    static String settings(Element device,boolean a3,boolean duplex,int dpi) throws IOException {
        String input=duplex ? "AdfDuplexInputCaps" : "AdfSimplexInputCaps";
        Element caps=(Element)device.getElementsByTagNameNS("*",input).item(0);
        if(caps==null) throw new IOException(duplex ? "设备不支持双面进纸，请切换单面" : "设备不支持单面进纸器");
        int width=dimension(caps,"MaxWidth",a3 ? 3508 : 2480);
        int height=dimension(caps,"MaxHeight",a3 ? 4961 : 3508);
        if(!allows(caps,"XResolution",""+dpi) || !allows(caps,"YResolution",""+dpi))
            throw new IOException("设备不支持 "+dpi+" dpi，请切换分辨率");
        if(!allows(caps,"ColorMode","RGB24") || !allows(caps,"DocumentFormat","image/jpeg"))
            throw new IOException("设备不支持彩色 JPEG 扫描");
        int max=text(caps,"MaxWidth").matches("[0-9]{1,6}") ? Integer.parseInt(text(caps,"MaxWidth")) : width;
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"+
            "<scan:ScanSettings xmlns:scan=\"http://schemas.hp.com/imaging/escl/2011/05/03\" xmlns:pwg=\"http://www.pwg.org/schemas/2010/12/sm\">"+
            "<pwg:Version>2.0</pwg:Version><scan:Intent>TextAndGraphic</scan:Intent>"+
            "<pwg:ScanRegions pwg:MustHonor=\"true\"><pwg:ScanRegion><pwg:Height>"+height+"</pwg:Height>"+
            "<pwg:ContentRegionUnits>escl:ThreeHundredthsOfInches</pwg:ContentRegionUnits>"+
            "<pwg:Width>"+width+"</pwg:Width><pwg:XOffset>"+((max-width)/2)+"</pwg:XOffset>"+
            "<pwg:YOffset>0</pwg:YOffset></pwg:ScanRegion></pwg:ScanRegions>"+
            "<pwg:InputSource>Feeder</pwg:InputSource><scan:Duplex>"+duplex+"</scan:Duplex>"+
            "<scan:ColorMode>RGB24</scan:ColorMode><scan:XResolution>"+dpi+"</scan:XResolution>"+
            "<scan:YResolution>"+dpi+"</scan:YResolution><pwg:DocumentFormat>image/jpeg</pwg:DocumentFormat></scan:ScanSettings>";
    }

    private void check() throws IOException {
        if(cancelled) throw new InterruptedIOException("已停止扫描");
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
            case 401: case 403: msg="设备拒绝访问，请检查扫描权限"; break;
            case 409: case 503: msg="扫描仪忙或进纸器缺纸，请检查设备"; break;
            case 400: case 415: msg="设备不接受当前扫描设置"; break;
            case 404: msg="未找到 eSCL 服务或进纸器无纸"; break;
            case 410: msg="扫描任务被设备取消"; break;
            default: msg="扫描仪响应异常";
        }
        return new IOException(msg+" ("+code+")");
    }

    private long copy(InputStream in,OutputStream out,long limit) throws IOException {
        byte[] buf=new byte[65536];
        long total=0;
        int n;
        while((n=in.read(buf))!=-1) {
            check();
            if((total+=n)>limit) throw new IOException("文件过大，请降低分辨率或分批处理");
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
            if(!"ScannerCapabilities".equals(root.getLocalName())) throw new IOException("不是 eSCL 扫描仪");
            return root;
        } finally { c.disconnect(); }
    }

    String jobUrl(String location) throws IOException {
        if(location==null) throw new IOException("扫描仪未返回任务地址");
        String path=new URL(new URL(base+"/ScanJobs/"),location).getPath();
        // Some devices advertise a hostname instead of the discovered IP. Never follow it.
        if(!path.matches("/eSCL/ScanJobs/[a-zA-Z0-9_~.-]+/?") ||
            path.matches(".*/\\.{1,2}/?")) throw new IOException("扫描仪返回了无效任务编号");
        return base+path.substring("/eSCL".length()).replaceFirst("/$","");
    }

    private String create(String xml) throws IOException {
        HttpURLConnection c=open(base+"/ScanJobs","POST");
        try {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type","text/xml; charset=utf-8");
            byte[] data=xml.getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(data.length);
            try(OutputStream out=c.getOutputStream()) { out.write(data); }
            if(c.getResponseCode()!=201) throw failure(c.getResponseCode());
            return jobUrl(c.getHeaderField("Location"));
        } finally { c.disconnect(); }
    }

    interface Receiver { void receive(File temp,int number) throws Exception; }

    void scan(boolean a3,boolean duplex,int dpi,File temp,Receiver receiver) throws Exception {
        String job=create(settings(capabilities(),a3,duplex,dpi));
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
                    if(count>=MAX_PAGES) throw new IOException("已达 500 页，请分批扫描");
                    retry=0;
                    try(InputStream in=new BufferedInputStream(c.getInputStream());
                        OutputStream out=new FileOutputStream(temp)) {
                        in.mark(4);
                        if(in.read()!=255 || in.read()!=216) throw new IOException("设备未返回 JPEG 页面");
                        in.reset();
                        total+=copy(in,out,Math.min(48L*1024*1024,MAX_BYTES-total));
                    }
                    check();
                    receiver.receive(temp,++count);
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

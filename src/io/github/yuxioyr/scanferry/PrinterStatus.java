package io.github.yuxioyr.scanferry;
import static io.github.yuxioyr.scanferry.Lang.tr;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Read-only IPP Get-Printer-Attributes (RFC 8010 / 8011) on a user-selected LAN endpoint. */
final class PrinterStatus {
    private static final String[] KEYS={"printer-make-and-model","printer-state","printer-state-reasons",
        "printer-state-message","queued-job-count","marker-names","marker-levels","marker-colors",
        "printer-supply","printer-supply-description"};
    final String endpoint;
    final Map<String,List<String>> values=new HashMap<>();

    PrinterStatus(String input) throws IOException {
        String[] parts=input.trim().split("/",2);
        String authority=parts[0].contains(":") ? parts[0] : parts[0]+":631";
        new Escl(authority); // same IPv4, port and private-address restrictions as scanning
        String path=parts.length==1 ? "ipp/print" : parts[1];
        if(path.length()>192 || path.contains("..") || !path.matches("[A-Za-z0-9_./~-]*"))
            throw new IOException(tr("打印机路径无效","Invalid printer path"));
        endpoint=authority+"/"+path;
    }

    private static void attribute(DataOutputStream out,int tag,String key,String value) throws IOException {
        byte[] bytes=value.getBytes(StandardCharsets.UTF_8);
        out.writeByte(tag);out.writeShort(key.length());out.writeBytes(key);
        out.writeShort(bytes.length);out.write(bytes);
    }

    byte[] request() throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        DataOutputStream out=new DataOutputStream(bytes);
        out.writeShort(0x0101);out.writeShort(0x000b);out.writeInt(1);out.writeByte(1);
        attribute(out,0x47,"attributes-charset","utf-8");
        attribute(out,0x48,"attributes-natural-language","en");
        attribute(out,0x45,"printer-uri","ipp://"+endpoint);
        for(int i=0;i<KEYS.length;i++)
            attribute(out,0x44,i==0 ? "requested-attributes" : "",KEYS[i]);
        out.writeByte(3);
        return bytes.toByteArray();
    }

    void query() throws IOException {
        HttpURLConnection c=(HttpURLConnection)new URL("http://"+endpoint).openConnection(Proxy.NO_PROXY);
        try {
            c.setInstanceFollowRedirects(false);c.setUseCaches(false);
            c.setConnectTimeout(4000);c.setReadTimeout(6000);
            c.setRequestMethod("POST");c.setDoOutput(true);
            c.setRequestProperty("Content-Type","application/ipp");
            byte[] data=request();
            c.setFixedLengthStreamingMode(data.length);
            try(OutputStream out=c.getOutputStream()){out.write(data);}
            if(c.getResponseCode()!=200) throw new IOException(tr("打印机拒绝查询，请检查 IPP 地址或权限","Query rejected. Check IPP address or permissions"));
            try(InputStream stream=c.getInputStream()){
                ByteArrayOutputStream result=new ByteArrayOutputStream();
                byte[] block=new byte[4096];
                for(int n;(n=stream.read(block))!=-1;){
                    if(result.size()+n>524288) throw new IOException(tr("打印机响应过大","Printer response too large"));
                    result.write(block,0,n);
                }
                parse(result.toByteArray());
            }
        } finally {c.disconnect();}
    }

    private static byte[] field(DataInputStream in) throws IOException {
        byte[] b=new byte[in.readUnsignedShort()];in.readFully(b);return b;
    }
    void parse(byte[] bytes) throws IOException {
        values.clear();
        DataInputStream in=new DataInputStream(new ByteArrayInputStream(bytes));
        int version=in.readUnsignedShort();
        if(version<0x0100 || version>0x0202 || in.readUnsignedShort()>0xff || in.readInt()!=1)
            throw new IOException(tr("打印机不支持此 IPP 查询","Unsupported IPP query"));
        String key="";int group=0;
        for(int i=0;i<4096;i++){
            int tag=in.readUnsignedByte();
            if(tag==3 && !values.isEmpty()) return;
            if(tag<16){group=tag;key="";continue;}
            byte[] name=field(in),data=field(in);
            if(name.length>0) key=new String(name,StandardCharsets.UTF_8);
            if(group!=4 || !Arrays.asList(KEYS).contains(key)) continue;
            String value;
            if((tag==0x21 || tag==0x23) && data.length==4)
                value=Integer.toString(new DataInputStream(new ByteArrayInputStream(data)).readInt());
            else if(tag==0x30 || tag>=0x40 && tag<=0x49)
                value=new String(data,StandardCharsets.UTF_8).trim();
            else continue;
            List<String> list=values.computeIfAbsent(key,k->new ArrayList<>());
            if(list.size()<64) list.add(value);
        }
        throw new IOException(tr("打印机没有返回状态信息","No printer status returned"));
    }

    List<String> all(String key){return values.getOrDefault(key,Collections.emptyList());}
    String get(String key,int i){return i<all(key).size() ? all(key).get(i) : "";}
    private static int number(String s){
        try {return Integer.parseInt(s);} catch(NumberFormatException e){return -1;}
    }
    static final class Supply {
        final String name,color;
        final int percent;
        Supply(String name,String color,int level){
            this.name=name;this.color=color;this.percent=level>=0 && level<=100 ? level : -1;
        }
    }
    List<Supply> supplies(){
        ArrayList<Supply> markers=new ArrayList<>(),supplies=new ArrayList<>();
        boolean hasLevel=false;
        for(int i=0;i<Math.max(all("marker-names").size(),all("marker-levels").size());i++){
            Supply item=new Supply(get("marker-names",i),get("marker-colors",i),number(get("marker-levels",i)));
            markers.add(item);hasLevel|=item.percent>=0;
        }
        if(hasLevel) return markers;
        for(String entry:all("printer-supply")){
            Map<String,String> fields=new HashMap<>();
            for(String part:entry.split(";")){
                String[] pair=part.split("=",2);
                if(pair.length==2) fields.put(pair[0].trim().toLowerCase(Locale.ROOT),pair[1].trim());
            }
            String name=get("printer-supply-description",supplies.size());
            if(name.isEmpty()) name=fields.getOrDefault("type","");
            int level=number(fields.get("level")),max=number(fields.get("maxcapacity"));
            if("percent".equalsIgnoreCase(fields.get("unit"))) max=100;
            int pct=level<0 || max<=0 || level>max ? -1 : (int)Math.round(100.0*level/max);
            supplies.add(new Supply(name,fields.getOrDefault("colorantname",""),pct));
        }
        return supplies.isEmpty() ? markers : supplies;
    }
}

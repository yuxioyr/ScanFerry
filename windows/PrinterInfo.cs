using System;
using System.Buffers.Binary;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using static Ui;

internal sealed class PrinterInfo : Form
{
    readonly TextBox address=new(){Dock=DockStyle.Top,PlaceholderText="IP:631/ipp/print"};
    readonly FlowLayoutPanel rows=new(){Dock=DockStyle.Fill,FlowDirection=FlowDirection.TopDown,WrapContents=false,AutoScroll=true};
    readonly Button check=new(){Dock=DockStyle.Top,Height=40,Text=T("查询","Check")};
    readonly CancellationTokenSource stop=new();
    internal PrinterInfo(ScannerPreferences preferences,string? scanner)
    {
        Text=T("打印机状态与耗材","Printer status & supplies");
        Font=new Font("Microsoft YaHei UI",10);
        Padding=new Padding(18);ClientSize=new Size(510,510);MinimumSize=new Size(440,350);
        BackColor=Color.White;StartPosition=FormStartPosition.CenterParent;
        string ip=Regex.Match(scanner??"",@"\b(?:\d{1,3}\.){3}\d{1,3}\b").Value;
        address.Text=preferences.Printer.Length>0 ? preferences.Printer : ip;
        Controls.Add(rows);Controls.Add(check);Controls.Add(address);
        Controls.Add(new Label{Text=T("输入局域网打印机 IP，默认端口 631 和 /ipp/print。","Local printer IP. Default port 631 and /ipp/print."),Dock=DockStyle.Top,Height=32});
        if(ip.Length>0){
            var use=new Button{Text=T("使用扫描仪地址 ","Use scanner address ")+ip,Dock=DockStyle.Bottom,Height=36};
            use.Click+=(_,_)=>address.Text=ip;Controls.Add(use);
        }
        AcceptButton=check;
        void Clear(){while(rows.Controls.Count>0)rows.Controls[0].Dispose();}
        address.TextChanged+=(_,_)=>Clear();
        check.Click+=async (_,_)=>{
            Clear();check.Enabled=false;
            var input=address.Text.Trim();
            Line(T("正在查询…","Checking…"));
            try {
                var result=await Query(input,stop.Token);
                if(IsDisposed || address.Text.Trim()!=input)return;
                Clear();ShowResult(result);preferences.Printer=input;
            }catch(Exception e){
                if(!IsDisposed && address.Text.Trim()==input){
                    Clear();Line(T("无法查询，请核对网络、IPP 地址及权限。","Check your network, IPP address and permissions."));
                    Line(e.Message);
                }
            }finally{if(!IsDisposed){check.Enabled=true;check.Text=T("刷新","Refresh");}}
        };
    }
    protected override void Dispose(bool disposing){
        if(disposing && !stop.IsCancellationRequested){stop.Cancel();stop.Dispose();}
        base.Dispose(disposing);
    }
    void Line(string text) => rows.Controls.Add(new Label{AutoSize=true,MaximumSize=new Size(415,0),
        Margin=new Padding(5,9,2,2),UseMnemonic=false,Text=text});

    internal static Uri Endpoint(string value)
    {
        var m=Regex.Match(value,@"^((?:\d{1,3}\.){3}\d{1,3})(?::(\d{1,5}))?(/[a-zA-Z0-9_./~-]*)?$");
        int port=m.Groups[2].Success ? int.Parse(m.Groups[2].Value) : 631;
        if(!m.Success || port<1 || port>65535 || value.Contains("..") ||
            !IPAddress.TryParse(m.Groups[1].Value,out var ip) || ip.ToString()!=m.Groups[1].Value ||
            ip.GetAddressBytes() is not ([10,_,_,_] or [172,>=16 and <=31,_,_] or [192,168,_,_] or [169,254,_,_] or [127,_,_,_]))
            throw new IOException(T("请输入局域网 IPv4 地址。","Enter a local IPv4 address."));
        return new Uri($"http://{ip}:{port}"+(m.Groups[3].Success?m.Groups[3].Value:"/ipp/print"));
    }
    static readonly string[] keys=["printer-state","printer-state-message","printer-state-reasons","printer-make-and-model",
        "queued-job-count","marker-names","marker-levels","marker-colors","printer-supply","printer-supply-description"];

    internal static byte[] Request(Uri endpoint)
    {
        using var body=new MemoryStream();
        body.Write([1,1,0,11,0,0,0,1,1]); // IPP 1.1 Get-Printer-Attributes
        void Field(string s){
            byte[] data=Encoding.UTF8.GetBytes(s);
            body.WriteByte((byte)(data.Length>>8));body.WriteByte((byte)data.Length);body.Write(data);
        }
        void Attr(byte tag,string name,string value){body.WriteByte(tag);Field(name);Field(value);}
        Attr(0x47,"attributes-charset","utf-8");Attr(0x48,"attributes-natural-language","en");
        Attr(0x45,"printer-uri",$"ipp://{endpoint.Host}:{endpoint.Port}{endpoint.AbsolutePath}");
        for(int i=0;i<keys.Length;i++)Attr(0x44,i==0?"requested-attributes":"",keys[i]);
        body.WriteByte(3);return body.ToArray();
    }

    internal static async Task<Dictionary<string,List<string>>> Query(string input,CancellationToken token)
    {
        Uri endpoint=Endpoint(input);
        using var client=new HttpClient(new HttpClientHandler{UseProxy=false,AllowAutoRedirect=false,UseCookies=false}){
            Timeout=TimeSpan.FromSeconds(8),MaxResponseContentBufferSize=524288};
        using var data=new ByteArrayContent(Request(endpoint));
        data.Headers.ContentType=new("application/ipp");
        using var response=await client.PostAsync(endpoint,data,token);
        response.EnsureSuccessStatusCode();
        return Parse(await response.Content.ReadAsByteArrayAsync(token));
    }

    internal static Dictionary<string,List<string>> Parse(byte[] bytes)
    {
        if(bytes.Length<9 || bytes[0] is not (1 or 2) || bytes[2]!=0 || BinaryPrimitives.ReadInt32BigEndian(bytes.AsSpan(4))!=1)
            throw new InvalidDataException();
        int pos=8,group=0;
        var result=new Dictionary<string,List<string>>();
        byte[] Field(){
            if(pos+2>bytes.Length)throw new InvalidDataException();
            int size=BinaryPrimitives.ReadUInt16BigEndian(bytes.AsSpan(pos));pos+=2;
            if(pos+size>bytes.Length)throw new InvalidDataException();
            var field=bytes.AsSpan(pos,size).ToArray();pos+=size;return field;
        }
        string key="";
        for(int n=0;n<4096 && pos<bytes.Length;n++){
            byte tag=bytes[pos++];
            if(tag==3 && result.Count>0)return result;
            if(tag<16){group=tag;key="";continue;}
            var name=Field();var val=Field();
            if(name.Length>0)key=Encoding.UTF8.GetString(name);
            if(group!=4 || !keys.Contains(key))continue;
            string? value=tag switch{
                0x21 or 0x23 when val.Length==4=>BinaryPrimitives.ReadInt32BigEndian(val).ToString(),
                0x30 or >=0x40 and <=0x49=>Encoding.UTF8.GetString(val).Trim(),_=>null
            };
            if(value==null)continue;
            if(!result.ContainsKey(key))result[key]=[];
            if(result[key].Count<64)result[key].Add(value);
        }
        throw new InvalidDataException();
    }

    internal static IEnumerable<(string name,string color,int level)> Supplies(Dictionary<string,List<string>> data)
    {
        List<string> Values(string k)=>data.GetValueOrDefault(k)??[];
        string Get(string k,int i)=>Values(k).ElementAtOrDefault(i)??"";
        int Number(string? s)=>int.TryParse(s,out int n)?n:-1;
        if(Values("marker-levels").Any(v=>Number(v) is >=0 and <=100) || Values("printer-supply").Count==0){
            for(int i=0;i<Math.Max(Values("marker-names").Count,Values("marker-levels").Count);i++){
                int level=Number(Get("marker-levels",i));
                yield return(Get("marker-names",i),Get("marker-colors",i),level is >=0 and <=100 ? level : -1);
            }
        }else{
            int i=0;
            foreach(string raw in Values("printer-supply")){
                var fields=new Dictionary<string,string>(StringComparer.OrdinalIgnoreCase);
                foreach(string pair in raw.Split(';'))if(pair.Split('=',2) is [var k,var v])fields[k.Trim()]=v.Trim();
                string label=Get("printer-supply-description",i++);
                int level=Number(fields.GetValueOrDefault("level"));
                int max=fields.GetValueOrDefault("unit")=="percent"?100:Number(fields.GetValueOrDefault("maxcapacity"));
                yield return(label.Length>0?label:fields.GetValueOrDefault("type")??"",fields.GetValueOrDefault("colorantname")??"",
                    level>=0 && max>0 && level<=max ? (int)Math.Round(100d*level/max) : -1);
            }
        }
    }

    void ShowResult(Dictionary<string,List<string>> data)
    {
        string Get(string k)=>data.GetValueOrDefault(k)?.FirstOrDefault()??"";
        Line(Get("printer-make-and-model"));
        string state=Get("printer-state") switch{
            "3"=>T("空闲","Idle"),"4"=>T("正在打印","Printing"),"5"=>T("已停止","Stopped"),_=>T("状态未知","Unknown state")
        };
        Line(state+(Get("queued-job-count") is {Length:>0} jobs?T(" · 队列任务 "," · Jobs queued ")+jobs:""));
        foreach(var reason in data.GetValueOrDefault("printer-state-reasons")??[]){
            if(reason=="none")continue;
            Line(Regex.Replace(reason,"-(warning|report|error)$","") switch {
                "media-empty" or "media-needed"=>T("有纸盒缺纸","Check paper trays"),
                "media-jam"=>T("卡纸","Paper jam"),"door-open" or "cover-open"=>T("盖板打开","Cover open"),
                "toner-low" or "marker-supply-low"=>T("墨水或碳粉偏低","Ink or toner low"),
                "toner-empty" or "marker-supply-empty"=>T("墨水或碳粉已耗尽","Out of ink or toner"),
                "paused"=>T("已暂停","Paused"),"offline"=>T("离线","Offline"),_=>reason
            });
        }
        if(Get("printer-state-message").Length>0)Line(Get("printer-state-message"));
        int i=0;
        foreach(var (name,color,level) in Supplies(data)){
            i++;
            string label=name.ToLowerInvariant() switch {
                "black toner"=>T("黑色碳粉",name),"yellow toner"=>T("黄色碳粉",name),
                "cyan toner"=>T("青色碳粉",name),"magenta toner"=>T("品红色碳粉",name),
                ""=>color.Length>0 ? color : T("耗材 ","Supply ")+i,_=>name
            };
            Line(label+"    "+(level>=0?level+"%":T("未提供","Unknown")));
            if(level<0)continue;
            var strip=new Panel{Width=340,Height=9,BackColor=Color.WhiteSmoke};
            strip.Controls.Add(new Panel{Width=340*level/100,Height=9,
                BackColor=Regex.IsMatch(color,"^#[0-9a-fA-F]{6}$") ? ColorTranslator.FromHtml(color):Color.Teal});
            rows.Controls.Add(strip);
        }
        if(i==0)Line(T("设备未提供耗材余量。","No supply levels reported."));
    }
}

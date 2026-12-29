using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Imaging;
using System.Drawing.Printing;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using PaperSource = NAPS2.Scan.PaperSource;
using Windows.Data.Pdf;
using Windows.Storage;
using Windows.Storage.Streams;
using static Ui;

internal sealed partial class Desktop
{
    readonly Button language=ActionButton(T("语言","Language")), printerInfo=ActionButton(T("打印机状态","Printer status"));
    readonly Button importButton=ActionButton(T("导入","Import")), printButton=ActionButton(T("打印","Print")),
        editButton=ActionButton(T("整理","Edit"));
    readonly TableLayoutPanel editBar=Grid([-1,-1,-1,-1,-1,-1], [40],Color.White);
    int SelectedIndex => currentBatch.Find(gallery.CurrentSheet);
    internal bool ReloadLanguage {get; private set;}

    void InitEditor(TableLayoutPanel right)
    {
        editBar.Visible=false;
        editBar.AutoSize=true;
        editBar.AutoSizeMode=AutoSizeMode.GrowAndShrink;
        right.Controls.Add(editBar,0,1);
        language.Click+=(_,_)=>ShowTools(language,
            (T("跟随系统","System default"),()=>SwitchLanguage("system")),
            ("简体中文",()=>SwitchLanguage("zh")),("English",()=>SwitchLanguage("en")));
        printerInfo.Click+=(_,_)=>{
            using var dialog=new PrinterInfo(preferences,Selected?.Name);
            dialog.ShowDialog(this);
        };
        importButton.Click+=async (_,_)=>await ImportPages();
        printButton.Click+=(_,_)=>PrintPages();
        editButton.Click+=(_,_)=>{
            editBar.Visible=!editBar.Visible;
            editButton.Text=editBar.Visible ? T("完成","Done") : T("整理","Edit");
            UpdatePreview();
        };
        void Tool(int col,string label,Action<Button> onClick){
            var b=ActionButton(label);
            b.Click+=(_,_)=>{if(SelectedIndex>=0) onClick(b);};
            editBar.Controls.Add(b,col,0);
        }
        Tool(0,T("定位","Go to"),_=>ChooseNumber(false));
        Tool(1,T("移动","Move"),_=>ChooseNumber(true));
        Tool(2,T("旋转","Rotate"),b=>ShowTools(b,
            (T("当前面右转 90°","This side · clockwise 90°"),()=>Rotate(RotateFlipType.Rotate90FlipNone,false)),
            (T("当前面左转 90°","This side · counterclockwise 90°"),()=>Rotate(RotateFlipType.Rotate270FlipNone,false)),
            (T("当前面旋转 180°","This side · 180°"),()=>Rotate(RotateFlipType.Rotate180FlipNone,false)),
            (T("整张右转 90°","Sheet · clockwise 90°"),()=>Rotate(RotateFlipType.Rotate90FlipNone,true)),
            (T("整张左转 90°","Sheet · counterclockwise 90°"),()=>Rotate(RotateFlipType.Rotate270FlipNone,true)),
            (T("整张旋转 180°","Sheet · 180°"),()=>Rotate(RotateFlipType.Rotate180FlipNone,true))));
        Tool(3,T("补扫","Rescan"),b=>ShowTools(b,
            (profile.Source==PaperSource.Flatbed || currentBatch.Rows[SelectedIndex].Paths.Count()==1 ?
                T("替换选中面","Replace selected side") : T("原位替换整张","Replace this sheet"),
                async ()=>await CaptureSheets(SelectedIndex,true,false)),
            (T("插入到本张之前","Insert before"),async ()=>await CaptureSheets(SelectedIndex,false,false)),
            (T("插入到本张之后","Insert after"),async ()=>await CaptureSheets(SelectedIndex+1,false,false))));
        Tool(4,T("删除","Delete"),b=>ShowTools(b,(T("仅删当前面","This side"),()=>Delete(false,false)),
            (T("删除整张","Whole sheet"),()=>Delete(true,false))));
        Tool(5,T("清空","Clear"),_=>Delete(true,true));
        gallery.SheetMoved+=(from,to)=>MoveSheet(currentBatch.Find(from),currentBatch.Find(to));
    }

    static void ShowTools(Button owner,params (string label,Action action)[] actions)
    {
        var menu=new ContextMenuStrip();
        foreach(var item in actions) menu.Items.Add(item.label,null,(_,_)=>item.action());
        menu.Closed+=(_,_)=>{
            if(owner.IsHandleCreated)owner.BeginInvoke(()=>menu.Dispose());
            else menu.Dispose();
        };
        menu.Show(owner,0,owner.Height);
    }

    void SwitchLanguage(string code)
    {
        try {
            preferences.Language=code;
            ReloadLanguage=true;
            Close();
        } catch(Exception e){status.Text=e.Message;}
    }

    void RestorePages()
    {
        try {ShowBatch(PageBatch.Load(preferences.BatchFile),0);}
        catch(Exception){status.Text=T("无法恢复上批页面，请检查扫描目录。","Check the scan folder to restore the previous batch.");}
    }

    void ShowBatch(PageBatch batch,int focus)
    {
        currentBatch=batch;
        gallery.ClearPages();
        foreach(var s in batch.Rows){
            if(s.Front!=null) gallery.Append(s.Duplex ? 2*s.Number-1 : s.Number,s.Front,s.Duplex);
            if(s.Back!=null) gallery.Append(2*s.Number,s.Back,true);
        }
        if(batch.Count==0){
            editBar.Visible=false;
            editButton.Text=T("整理","Edit");
            folder=null;
        } else {
            int pos=Math.Clamp(focus,0,batch.Pages-1);
            folder=Path.GetDirectoryName(batch.Paths[pos]);
            gallery.SelectPage(pos);
        }
        UpdatePreview();
    }

    void CommitBatch(PageBatch next,int focus)
    {
        next.Store(preferences.BatchFile);
        ShowBatch(next,focus);
        status.Text=T("已保存当前页序，原文件保留。","Order saved. Original files retained.");
    }

    void MoveSheet(int from,int to)
    {
        if(from==to || from<0 || to<0 || scanning || exporting)return;
        try {
            int offset=gallery.CurrentIndex-currentBatch.First(from);
            var next=currentBatch.Move(from,to);
            CommitBatch(next,next.First(to)+offset);
        } catch(Exception e){status.Text=e.Message;}
    }

    void ChooseNumber(bool move)
    {
        int index=SelectedIndex;
        using var d=new Form { Text=move ? T("移动整张","Move sheet") : T("定位","Go to"),Font=Font,
            StartPosition=FormStartPosition.CenterParent,FormBorderStyle=FormBorderStyle.FixedDialog,
            MaximizeBox=false,MinimizeBox=false,ClientSize=new Size(340,124),Padding=new Padding(12)};
        var layout=Grid([-1,110],[48,48],Color.White);
        var n=new NumericUpDown {Minimum=1, Maximum=currentBatch.Count, Value=index+1,Anchor=AnchorStyles.Left|AnchorStyles.Right};
        var ok=ActionButton(T("确定","OK"),true);ok.DialogResult=DialogResult.OK;
        layout.Controls.Add(Caption(T("张序号","Position")+$" (1–{currentBatch.Count})"),0,0);
        layout.Controls.Add(n,1,0);layout.Controls.Add(ok,1,1);
        d.Controls.Add(layout);d.AcceptButton=ok;n.Select(0,n.Text.Length);
        if(d.ShowDialog(this)!=DialogResult.OK)return;
        if(move) MoveSheet(index,(int)n.Value-1);
        else gallery.SelectPage(currentBatch.First((int)n.Value-1));
    }

    void Delete(bool both,bool all)
    {
        string prompt=all ? T("清空预览？","Clear the preview?") :
            both ? T("从批次删除这一整张？","Remove this sheet?") : T("从批次删除当前面？","Remove this side?");
        if(MessageBox.Show(this,prompt+T("原文件将保留。"," Original files will remain."),Text,MessageBoxButtons.OKCancel,
            MessageBoxIcon.Question,MessageBoxDefaultButton.Button2)!=DialogResult.OK)return;
        try {CommitBatch(all ? new PageBatch() : currentBatch.Delete(SelectedIndex,gallery.IsBack,both),
            all ? 0 : both ? currentBatch.First(SelectedIndex) : gallery.CurrentIndex);}
        catch(Exception e){status.Text=e.Message;}
    }

    void Busy(bool value)
    {
        exporting=value;
        refresh.Enabled=local.Enabled=devices.Enabled=hidden.Enabled=!value;
        UpdateSettings();UpdatePreview();
    }

    void Rotate(RotateFlipType rotation,bool both)
    {
        int index=SelectedIndex;
        bool back=gallery.IsBack;
        var row=currentBatch.Rows[index];
        try {
            var files=both ? row.Paths.ToArray() : [currentBatch.Paths[gallery.CurrentIndex]];
            string dir=Scanner.NewFolder(profile.Output);
            string[] paths=files.Select((f,i)=>{
                using var image=Image.FromFile(f);
                image.RotateFlip(rotation);
                string path=Path.Combine(dir,$"rotate{i+1}.png");
                image.Save(path,ImageFormat.Png);
                return path;
            }).ToArray();
            CommitBatch(currentBatch.Replace(index,back,paths.Length==2,paths),gallery.CurrentIndex);
        }catch(Exception e){status.Text=e.Message;}
    }

    internal static async Task<PageBatch> ImportFiles(string[] inputs,string dir)
    {
        var result=new PageBatch();
        long bytes=0;
        int page=0;
        string Next(){
            if(page>=500)throw new IOException(T("已达 500 页。","500 page limit reached."));
            return Path.Combine(dir,$"page{++page:D4}.png");
        }
        void Add(string path){
            bytes+=new FileInfo(path).Length;
            if(bytes>500L*1024*1024)throw new IOException(T("超过 500 MB。","500 MB limit exceeded."));
            result.Add(page,path,false);
        }
        foreach(var input in inputs){
            if(Path.GetExtension(input).Equals(".pdf",StringComparison.OrdinalIgnoreCase)){
                var doc=await PdfDocument.LoadFromFileAsync(await StorageFile.GetFileFromPathAsync(input));
                for(uint i=0;i<doc.PageCount;i++){
                    using var p=doc.GetPage(i);
                    var size=p.Size;
                    double ratio=2600/Math.Max(size.Width,size.Height);
                    using var buffer=new InMemoryRandomAccessStream();
                    string path=Next();
                    await p.RenderToStreamAsync(buffer,new PdfPageRenderOptions{
                        DestinationWidth=(uint)Math.Max(1,size.Width*ratio),DestinationHeight=(uint)Math.Max(1,size.Height*ratio),
                        BitmapEncoderId=Windows.Graphics.Imaging.BitmapEncoder.PngEncoderId});
                    buffer.Seek(0);
                    using(var output=File.Create(path)) await buffer.AsStreamForRead().CopyToAsync(output);
                    Add(path);
                }
            }else{
                using var image=Image.FromFile(input);
                if((long)image.Width*image.Height>70000000)throw new IOException(T("图片过大","Image too large"));
                bool multi=image.FrameDimensionsList.Contains(FrameDimension.Page.Guid);
                int count=multi?image.GetFrameCount(FrameDimension.Page):1;
                for(int i=0;i<count;i++){
                    if(multi)image.SelectActiveFrame(FrameDimension.Page,i);
                    string path=Next();
                    using var bitmap=new Bitmap(image.Width,image.Height);
                    using(var g=Graphics.FromImage(bitmap)){g.Clear(Color.White);g.DrawImage(image,0,0,image.Width,image.Height);}
                    bitmap.Save(path,ImageFormat.Png);Add(path);
                }
            }
        }
        return result;
    }

    async Task ImportPages()
    {
        using var dialog=new OpenFileDialog{Filter=T("图片或 PDF","Images or PDF")+"|*.jpg;*.jpeg;*.png;*.tif;*.tiff;*.bmp;*.pdf", Multiselect=true};
        if(dialog.ShowDialog(this)!=DialogResult.OK)return;
        Busy(true);status.Text=T("正在导入…","Importing…");
        string result;
        try {
            var inputs=dialog.FileNames;
            var dir=Scanner.NewFolder(profile.Output);
            var imported=await Task.Run(()=>ImportFiles(inputs,dir));
            CommitBatch(currentBatch.Insert(currentBatch.Count,imported),currentBatch.Pages);
            result=T($"已追加 {imported.Pages} 页。",$"Added {imported.Pages} pages.");
        }catch(Exception e){result=T("导入未完成。","Import failed. ")+e.Message;}
        finally {Busy(false);}
        status.Text=result;
    }

    void PrintPages()
    {
        try {
            string[] paths=currentBatch.Paths;
            using var doc=new PrintDocument{DocumentName=T("纸渡扫描件","ScanFerry scans")};
            var settings=doc.PrinterSettings;
            settings.MinimumPage=settings.FromPage=1;
            settings.MaximumPage=settings.ToPage=paths.Length;
            var paperSize=settings.PaperSizes.Cast<PaperSize>().FirstOrDefault(s=>s.PaperName==profile.Paper);
            if(paperSize!=null) doc.DefaultPageSettings.PaperSize=paperSize;
            using var dialog=new PrintDialog{Document=doc,AllowSomePages=true,UseEXDialog=true};
            if(dialog.ShowDialog(this)!=DialogResult.OK)return;
            settings=doc.PrinterSettings;
            bool range=settings.PrintRange==PrintRange.SomePages;
            int pos=range?settings.FromPage-1:0,end=range?settings.ToPage:paths.Length;
            if(pos<0 || pos>=end || end>paths.Length) return;
            doc.PrintPage+=(_,e)=>{
                using var image=Image.FromFile(paths[pos++]);
                var area=e.PageSettings.PrintableArea;
                if((area.Width>area.Height)!=(image.Width>image.Height))image.RotateFlip(RotateFlipType.Rotate90FlipNone);
                float scale=Math.Min(area.Width/image.Width,area.Height/image.Height);
                float w=image.Width*scale,h=image.Height*scale;
                e.Graphics!.DrawImage(image,(area.Width-w)/2,(area.Height-h)/2,w,h);
                e.HasMorePages=pos<end;
            };
            doc.Print();
        }catch(Exception e){status.Text=T("打印失败。","Print failed. ")+e.Message;}
    }

    async Task CaptureSheets(int index,bool replace,bool append)
    {
        var device=Selected;
        if(device==null || operation!=null || exporting){
            status.Text=T("请先选择扫描仪。","Select a scanner first.");return;
        }
        bool back=gallery.IsBack;
        int focus=replace?gallery.CurrentIndex:currentBatch.First(index);
        var plan=profile;
        if(!append && plan.Native){status.Text=T("补扫前请关闭厂商界面。","Disable the native interface for rescans.");return;}
        if(!append)plan=plan with {SkipBlank=false};
        if(replace && plan.Source!=PaperSource.Flatbed)
            plan=plan with {Source=currentBatch.Rows[index].Paths.Count()==2 ? PaperSource.Duplex : PaperSource.Feeder};
        string prompt=append ? T("追加到当前批次？","Append to the current batch?") :
            replace && !plan.Duplex ? T("只替换当前面。请将这一面朝向扫描面。","Replace this side only. Load this side for scanning.") :
            T("请只放一张纸，扫描后核对。","Load one sheet for review.");
        if(MessageBox.Show(this,$"{device.Name}\n{plan.Paper} · {plan.Feed}\n{prompt}",Text,
            MessageBoxButtons.OKCancel,MessageBoxIcon.Question)!=DialogResult.OK)return;
        using var cts=new CancellationTokenSource(TimeSpan.FromMinutes(20));
        operation=cts;scanning=true;
        refresh.Enabled=local.Enabled=advanced.Enabled=paper.Enabled=width.Enabled=height.Enabled=devices.Enabled=hidden.Enabled=pin.Enabled=false;
        start.Text=T("停止扫描","Stop scan");start.Enabled=true;UpdatePreview();
        status.Text=T("正在扫描，原页已保留…","Scanning. Originals kept…");
        string outcome;
        var partial=new PageBatch();
        string? dir=null;
        var owner=Handle;
        bool committed=false;
        try {
            await Task.Run(()=>{
                using var mutex=Scanner.AcquireScanner();
                try {
                    int number=0;
                    Devices.Scan(device.Id,plan,_=>{dir=Scanner.NewFolder(plan.Output);return true;},n=>{
                        number=n;
                        if(!append && n>(plan.Duplex?2:1))throw new IOException(T("页数超出预期，请只放一张。","Extra pages. Load one sheet only."));
                        return Path.Combine(dir!,plan.PageName(n));
                    },count=>{
                        if(count>0)partial.Add(number,Path.Combine(dir!,plan.PageName(number)),plan.Duplex);
                    },cts.Token,owner).GetAwaiter().GetResult();
                } finally {mutex.ReleaseMutex();}
            });
            cts.Token.ThrowIfCancellationRequested();
            start.Enabled=false;
            if(partial.Pages==0 || !append && partial.Pages!=(plan.Duplex?2:1))
                throw new IOException(T("未收到完整页面，原页未变。","Incomplete scan. Originals kept."));
            var next=replace ? currentBatch.Replace(index,back,plan.Duplex,partial.Paths) : currentBatch.Insert(index,partial);
            next.Validate();
            if(append || Review( partial,replace)){
                CommitBatch(next,focus);committed=true;
                outcome=append && plan.Duplex && partial.Pages%2!=0 ?
                    T("正反面数量不一致，请核对。","Check for missing sides.") :
                    T("已保存到当前批次。","Batch updated.");
                if(append)try {preferences.Remember(device.Id,plan,partial.Pages);}catch(IOException){}
            }else outcome=T("已取消，原页未变。","Cancelled. Originals kept.");
        }catch(Exception ex){outcome=Devices.Error(ex);}
        finally {
            operation=null;scanning=false;
            if(!committed && !append)foreach(string f in partial.Paths)try{File.Delete(f);}catch(Exception){}
            refresh.Enabled=local.Enabled=devices.Enabled=hidden.Enabled=true;
            UpdateSettings();UpdatePreview();
        }
        status.Text=outcome;
    }

    bool Review(PageBatch pending,bool replace)
    {
        using var d=new Form{Text=T("核对补扫 · 点击放大","Review rescan · Click to zoom"),Font=Font,
            StartPosition=FormStartPosition.CenterParent,ClientSize=new Size(570,490),MinimumSize=new Size(400,350)};
        var pages=new PageGallery();
        foreach(var s in pending.Rows){
            if(s.Front!=null)pages.Append(1,s.Front,s.Duplex);
            if(s.Back!=null)pages.Append(2,s.Back,true);
        }
        var layout=Grid([-1,130,130],[-1,50],Color.White);
        layout.Controls.Add(pages,0,0);layout.SetColumnSpan(pages,3);
        var ok=ActionButton(replace?T("确认替换","Replace"):T("确认插入","Insert"),true);
        var cancel=ActionButton(T("取消","Cancel"));
        ok.DialogResult=DialogResult.OK;cancel.DialogResult=DialogResult.Cancel;
        layout.Controls.Add(ok,2,1);layout.Controls.Add(cancel,1,1);d.CancelButton=cancel;
        d.Controls.Add(layout);
        return d.ShowDialog(this)==DialogResult.OK;
    }
}

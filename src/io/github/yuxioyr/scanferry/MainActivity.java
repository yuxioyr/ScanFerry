package io.github.yuxioyr.scanferry;
import static io.github.yuxioyr.scanferry.Lang.tr;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.os.*;
import android.print.*;
import android.provider.DocumentsContract;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.w3c.dom.Element;

@SuppressWarnings("deprecation")
public final class MainActivity extends Activity {
    static final int INK=0xff103B40, MUTED=0xff536987, BLUE=0xff006B65,
        PALE=0xffdcf4ef, BG=0xfff2f6f6, WHITE=Color.WHITE, GREEN=0xff087563;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ExecutorService thumbnails=Executors.newFixedThreadPool(2);
    private final ExecutorService details=Executors.newSingleThreadExecutor();
    private final LruCache<String,Bitmap> cache=new LruCache<String,Bitmap>(12*1024*1024) {
        @Override protected int sizeOf(String key,Bitmap b){return b.getByteCount();}
    };
    private Pages pages;
    private Batch batch;
    private int selected=-1;
    private LinearLayout actions,tools;
    private TextView editHint;
    private Button edit,locate;
    private SharedPreferences prefs;
    private String address,model;
    private boolean a3,duplex,flip,high,busy,stopping;
    private boolean platen,deskew,crop;
    private ScanOptions.Tone tone;
    private Button languages,printer;
    private Escl scanning;
    private Discovery discovery;
    private LinearLayout root;
    private TextView device,summary,notice,total,empty;
    private Button choose,options,start,importBtn,print,clear,jpg,pdf;
    private static final int SAVE_PDF=2,SAVE_JPEG=3,SAVE_FOLDER=4;
    private GridView grid;
    private Tiles adapter;
    private String message;
    private int messageColor=MUTED;

    int dp(int n){ return Math.round(n*getResources().getDisplayMetrics().density); }
    GradientDrawable box(int color,int radius){
        GradientDrawable d=new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d;
    }
    LinearLayout row(boolean vertical){
        LinearLayout v=new LinearLayout(this);
        v.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);
        if(bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    Button button(String s,boolean primary,Runnable action){
        Button b=new Button(this);
        b.setText(s); b.setTextSize(14); b.setAllCaps(false);
        b.setPadding(dp(7),0,dp(7),0);
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setMinHeight(0); b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        style(b,primary);
        b.setOnClickListener(v->action.run());
        return b;
    }
    void style(Button b,boolean primary){
        b.setTextColor(primary ? WHITE : BLUE);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x294981c8),box(primary ? BLUE : PALE,11),null));
    }
    void add(LinearLayout parent,View child,int w,int h,int gap,float weight){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(w>0 ? dp(w) : w,h>0 ? dp(h) : h,weight);
        if(parent.getOrientation()==LinearLayout.VERTICAL) lp.topMargin=dp(gap);
        else lp.leftMargin=dp(gap);
        parent.addView(child,lp);
    }
    void inset(View view){
        view.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        prefs=getSharedPreferences("settings",MODE_PRIVATE);
        Lang.select(prefs.getString("language",""));
        message=tr("连接同一局域网内的扫描仪，或从手机导入文件。","Connect a scanner on this network or import a file.");
        try {pages=new Pages(this);batch=pages.snapshot();}
        catch(IOException e) {
            new AlertDialog.Builder(this).setTitle(tr("无法打开上次的页面","Cannot reopen saved pages"))
                .setMessage(e.getMessage()+tr("。原文件已保留，请检查可用空间并重启应用。",". The files are safe. Check free space and restart the app."))
                .setCancelable(false).setPositiveButton(tr("关闭","Close"),(d,w)->finish()).show();
            return;
        }
        address=prefs.getString("address","");
        model=prefs.getString("model","");
        restoreProfile("",false);
        if(!address.isEmpty()){
            restoreProfile(address,true);
            saveProfile();
        }
        if(!address.isEmpty()) message=tr("已记住扫描仪，开始扫描前会检查设备连接。","Scanner saved. Its connection will be checked before scanning.");
        build();
    }
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);
        if(grid==null) return;
        int first=grid.getFirstVisiblePosition();
        build();
        grid.setSelection(first);
    }
    private void build(){
        Configuration config=getResources().getConfiguration();
        boolean wide=config.screenWidthDp>=640 || (config.screenWidthDp>=500 && config.screenHeightDp<510);
        root=row(true); inset(root);
        root.setBackgroundColor(BG);
        LinearLayout header=row(false);
        header.setPadding(dp(10),0,dp(10),0);
        ImageView logo=new ImageView(this); logo.setImageResource(R.drawable.logo);
        if(config.screenWidthDp>=360) add(header,logo,32,32,0,0);
        TextView title=text(tr("纸渡扫描","ScanFerry"),18,INK,true);
        title.setSingleLine();title.setEllipsize(TextUtils.TruncateAt.END);
        title.setAutoSizeTextTypeUniformWithConfiguration(11,18,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        add(header,title,0,-1,6,1);
        languages=button(Lang.chinese ? "EN" : "中文",false,this::languageDialog);
        languages.setContentDescription("语言 / Language");
        add(header,languages,46,40,4,0);
        printer=button(tr("打印机","Printer"),false,this::printerDialog);
        add(header,printer,66,40,4,0);
        importBtn=button(tr("导入文件","Import"),false,this::pick);
        add(header,importBtn,72,40,4,0);
        add(root,header,-1,60,0,0);
        LinearLayout content=row(!wide);
        content.setPadding(dp(12),0,dp(12),dp(10));
        add(root,content,-1,0,0,1);
        LinearLayout card=row(true);
        card.setPadding(dp(14),dp(10),dp(14),dp(12));
        card.setBackground(box(WHITE,18));
        LinearLayout line=row(false);
        device=text("",16,INK,true); device.setMaxLines(2); device.setEllipsize(TextUtils.TruncateAt.END);
        add(line,device,0,-2,0,1);
        choose=button(tr("选择设备","Connect"),false,this::devices);
        add(line,choose,84,40,6,0); add(card,line,-1,-2,0,0);
        LinearLayout mode=row(false);
        summary=text("",14,MUTED,false);
        add(mode,summary,0,-2,0,1);
        options=button(tr("扫描设置","Settings"),false,this::configure);
        add(mode,options,84,40,6,0); add(card,mode,-1,-2,8,0);
        start=button(tr("开始扫描","Scan"),true,this::scan);
        add(card,start,-1,48,12,0);
        notice=text(message,13,messageColor,false);
        add(card,notice,-1,-2,8,0);
        ScrollView side=new ScrollView(this);
        side.addView(card);
        if(wide) add(content,side,Math.min(330,config.screenWidthDp*46/100),-1,0,0);
        else {
            add(content,side,-1,-2,0,0);
            content.addOnLayoutChangeListener((view,l,t,r,b,ol,ot,or,ob)->{
                int limit=Math.max(dp(96),(b-t)-dp(290));
                int desired=Math.min(card.getMeasuredHeight(),limit);
                if(desired>0 && side.getLayoutParams().height!=desired) {
                    side.getLayoutParams().height=desired;
                    side.requestLayout();
                }
            });
        }
        LinearLayout panel=row(true);
        panel.setBackground(box(WHITE,18));
        panel.setPadding(dp(10),dp(8),dp(10),dp(10));
        add(content,panel,wide ? 0 : -1,wide ? -1 : 0,10,1);
        LinearLayout bar=row(false);
        total=text("",16,INK,true);
        add(bar,total,0,-1,4,1);
        locate=button(tr("定位","Go to"),false,()->chooseSheet(false));
        add(bar,locate,60,38,4,0);
        edit=button(tr("整理","Edit"),false,()->selectPage(selected<0 ? Math.max(0,grid.getFirstVisiblePosition()) : -1));
        add(bar,edit,62,38,4,0);
        clear=button(tr("清空","Clear"),false,this::clearPages);
        add(bar,clear,62,38,6,0);
        add(panel,bar,-1,42,0,0);
        editHint=text("",12,MUTED,false);
        add(panel,editHint,-1,-2,2,0);
        FrameLayout stage=new FrameLayout(this);
        grid=new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT); grid.setColumnWidth(dp(100));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH); grid.setVerticalSpacing(dp(8));
        grid.setHorizontalSpacing(dp(8));
        grid.setAdapter(adapter=new Tiles());
        grid.setOnItemClickListener((p,v,i,id)->{
            if(busy && (selected>=0 || scanning==null)) return;
            if(selected<0 || selected==i) preview(i);
            else if(!busy) selectPage(i);
        });
        installDrag(grid);
        empty=text(tr("扫描或导入后，所有页面会显示在这里\n点击缩略图可放大查看","Scan or import pages to see them here.\nTap a thumbnail to zoom."),14,MUTED,false);
        empty.setGravity(Gravity.CENTER);
        stage.addView(grid); stage.addView(empty); grid.setEmptyView(empty);
        add(panel,stage,-1,0,6,1);
        actions=row(false);
        jpg=button(tr("保存图片","Save JPG"),false,()->saveAs(false));
        pdf=button(tr("保存 PDF","Save PDF"),true,()->saveAs(true));
        print=button(tr("打印","Print"),false,this::printPages);
        add(actions,jpg,0,48,0,1);
        add(actions,pdf,0,48,6,1);
        add(actions,print,0,48,6,.7f);
        add(panel,actions,-1,48,10,0);
        tools=row(false);
        add(tools,button(tr("旋转","Rotate"),false,this::rotatePage),0,46,0,1);
        add(tools,button(tr("补扫","Rescan"),true,this::rescan),0,46,5,1);
        add(tools,button(tr("移动","Move"),false,this::movePage),0,46,5,1);
        Button delete=button(tr("删除","Delete"),false,this::deletePage);
        delete.setTextColor(0xffac3424);delete.setBackground(box(0xffffefeb,11));
        add(tools,delete,0,46,5,1);
        add(panel,tools,-1,46,10,0);
        setContentView(root);
        update();
    }
    void enable(View v,boolean on){ v.setEnabled(on); v.setAlpha(on ? 1f : .47f); }
    void update(){
        device.setText(address.isEmpty() ? tr("尚未选择扫描仪","No scanner selected") : model+"\n"+address);
        choose.setText(address.isEmpty() ? tr("选择设备","Connect") : tr("更换设备","Change"));
        summary.setText((a3 ? "A3" : "A4")+" · "+(platen ? tr("玻璃平台","Flatbed") : duplex ? tr("双面","Duplex") : tr("单面","Simplex"))+" · "+
            (high ? "300" : "200")+" dpi\n"+processing()+
            (!platen && duplex ? flip ? tr(" · 背面 180°"," · Back 180°") : tr(" · 背面 0°"," · Back 0°") : ""));
        enable(languages,!busy);enable(printer,!busy);
        boolean editing=selected>=0;
        total.setText(editing ? tr("第 ","Sheet ")+(batch.sheet(selected)+1)+tr(" 张 / 共 "," of ")+batch.sheets.size()+tr(" 张","") :
            tr("页面预览  ","Preview · ")+batch.items.size()+tr(" 页"," pages"));
        edit.setText(editing ? tr("完成","Done") : tr("整理","Edit"));
        enable(edit,!busy && !batch.items.isEmpty());
        locate.setVisibility(editing ? View.VISIBLE : View.GONE);
        enable(locate,!busy);
        clear.setVisibility(editing ? View.GONE : View.VISIBLE);
        editHint.setVisibility(editing ? View.VISIBLE : View.GONE);
        editHint.setText(editing ? pageLabel(selected)+tr("  ·  再点放大，长按整张拖动"," · Tap again to zoom. Hold to move.") : "");
        actions.setVisibility(editing ? View.GONE : View.VISIBLE);
        tools.setVisibility(editing ? View.VISIBLE : View.GONE);
        for(int i=0;i<tools.getChildCount();i++) enable(tools.getChildAt(i),!busy);
        notice.setText(message); notice.setTextColor(messageColor);
        enable(choose,!busy); enable(options,!busy); enable(importBtn,!busy && !editing);
        enable(start,(!busy && !editing) || (scanning!=null && !stopping));
        start.setText(scanning!=null ? stopping ? tr("正在停止…","Stopping…") : tr("停止扫描","Stop scan") : platen ? tr("扫描玻璃平台","Scan flatbed") : duplex ? tr("开始双面扫描","Scan both sides") : tr("开始单面扫描","Scan one side"));
        enable(print,!busy && !batch.items.isEmpty()); enable(clear,!busy && !batch.items.isEmpty());
        enable(jpg,print.isEnabled());enable(pdf,print.isEnabled());
        if(busy) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    void status(String msg,int color){message=msg;messageColor=color;update();}
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    private String profilePrefix(String addr){
        return addr.isEmpty() ? "" : "scanner."+addr+".";
    }
    private void restoreProfile(String addr,boolean keepDefaults){
        String key=profilePrefix(addr);
        if(!prefs.contains(key+"a3") && keepDefaults) return;
        a3=prefs.getBoolean(key+"a3",false);duplex=prefs.getBoolean(key+"duplex",true);
        flip=prefs.getBoolean(key+"flip",!a3);high=prefs.getBoolean(key+"high",true);
        platen=prefs.getBoolean(key+"platen",false);
        deskew=prefs.getBoolean(key+"deskew",false);crop=prefs.getBoolean(key+"crop",false);
        tone=ScanOptions.Tone.valueOf(prefs.getString(key+"tone","COLOR"));
    }
    private void saveProfile(){
        String key=profilePrefix(address);
        SharedPreferences.Editor editor=prefs.edit().putBoolean(key+"a3",a3).putBoolean(key+"duplex",duplex)
            .putBoolean(key+"high",high).putBoolean(key+"flip",flip)
            .putBoolean(key+"platen",platen).putBoolean(key+"deskew",deskew)
            .putBoolean(key+"crop",crop).putString(key+"tone",tone.name());
        if(!address.isEmpty()){
            Set<String> saved=new HashSet<>(prefs.getStringSet("saved",Collections.emptySet()));
            saved.add(address);
            editor.putStringSet("saved",saved).putString(key+"name",model)
                .putString("address",address).putString("model",model);
        }
        editor.apply();
    }
    private void languageDialog(){
        String[] codes={"","zh","en"};
        int current=Arrays.asList(codes).indexOf(prefs.getString("language",""));
        new AlertDialog.Builder(this).setTitle("语言 / Language")
            .setSingleChoiceItems(new String[]{tr("跟随系统","System default"),"简体中文","English"},current,(d,i)->{
                d.dismiss();
                prefs.edit().putString("language",codes[i]).apply();
                Lang.select(codes[i]);
                int pos=grid.getFirstVisiblePosition();
                message=tr("语言设置已更新","Language updated");messageColor=GREEN;
                build();grid.setSelection(pos);
            }).setNegativeButton(tr("取消","Cancel"),null).show();
    }

    private void printerDialog(){
        LinearLayout body=row(true);body.setPadding(dp(18),dp(4),dp(18),dp(12));
        add(body,text(tr("输入打印机 IP，默认使用 631 端口和 /ipp/print。仅在可信局域网查询。","Enter the printer IP. Defaults to port 631 and /ipp/print. Use only on trusted networks."),13,MUTED,false),-1,-2,0,0);
        EditText field=new EditText(this);field.setSingleLine();
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        field.setHint("IP:631/ipp/print");
        String scanner=address.split(":")[0];
        field.setText(prefs.getString("printer",scanner));
        add(body,field,-1,48,5,0);
        LinearLayout results=row(true);
        ScrollView scroll=new ScrollView(this);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(tr("打印机状态与耗材","Printer status & supplies"))
            .setView(scroll).setNegativeButton(tr("关闭","Close"),null).create();
        LinearLayout buttons=row(false);
        if(!scanner.isEmpty()) add(buttons,button(tr("使用扫描仪 IP","Scanner IP"),false,()->field.setText(scanner)),0,46,0,1);
        Button query=button(tr("查询","Check"),true,()->{});
        add(buttons,query,0,46,5,1);add(body,buttons,-1,-2,6,0);
        add(body,results,-1,-2,12,0);
        field.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){results.removeAllViews();}
            public void afterTextChanged(android.text.Editable s){}
        });
        query.setOnClickListener(v->{
            PrinterStatus info;
            String input=field.getText().toString().trim();
            try {info=new PrinterStatus(input);}
            catch(IOException e){field.setError(tr("请输入有效的局域网打印机 IP 或 IP:端口/路径","Enter a local printer IP or IP:port/path"));return;}
            results.removeAllViews();
            add(results,text(tr("正在查询打印机…","Checking printer…"),14,MUTED,false),-1,-2,0,0);
            enable(query,false);
            worker.execute(()->{
                String failure=null;
                try {info.query();}
                catch(IOException | RuntimeException e){
                    failure=e instanceof IOException && !(e instanceof SocketException || e instanceof InterruptedIOException ||
                        e instanceof EOFException) && e.getMessage()!=null ? e.getMessage() :
                        tr("无法读取打印机状态。请检查网络、地址和 IPP 服务。","Unable to read status. Check the network, address and IPP service.");
                }
                String error=failure;
                ui(()->{
                    if(!dialog.isShowing()) return;
                    enable(query,true);query.setText(tr("刷新","Refresh"));results.removeAllViews();
                    if(!input.equals(field.getText().toString().trim())) return;
                    if(error!=null){add(results,text(error,14,0xffa14921,false),-1,-2,0,0);return;}
                    prefs.edit().putString("printer",input).apply();
                    showPrinter(results,info);
                });
            });
        });
        dialog.show();
    }

    private String reasonLabel(String reason){
        switch(reason.replaceFirst("-(warning|report|error)$","")){
            case "media-empty":return tr("有纸盒缺纸，请检查纸盒","A paper tray is empty");
            case "media-needed":return tr("请补充所需纸张","Load the requested paper");
            case "media-jam":return tr("卡纸","Paper jam");
            case "door-open":case "cover-open":return tr("盖板打开","Cover open");
            case "marker-supply-low":case "toner-low":return tr("墨量或碳粉偏低","Ink or toner low");
            case "marker-supply-empty":case "toner-empty":return tr("墨水或碳粉已用尽","Out of ink or toner");
            case "paused":return tr("已暂停","Paused");
            case "offline":return tr("离线","Offline");
            default:return reason;
        }
    }
    private String supplyLabel(String name){
        switch(name.toLowerCase(Locale.ROOT)){
            case "black toner":return tr("黑色碳粉","Black toner");
            case "cyan toner":return tr("青色碳粉","Cyan toner");
            case "magenta toner":return tr("品红色碳粉","Magenta toner");
            case "yellow toner":return tr("黄色碳粉","Yellow toner");
            case "black ink":return tr("黑色墨水","Black ink");
            case "cyan ink":return tr("青色墨水","Cyan ink");
            case "magenta ink":return tr("品红色墨水","Magenta ink");
            case "yellow ink":return tr("黄色墨水","Yellow ink");
            default:return name;
        }
    }
    private void showPrinter(LinearLayout results,PrinterStatus info){
        String state;
        switch(info.get("printer-state",0)){
            case "3":state=tr("空闲","Idle");break;
            case "4":state=tr("正在打印","Printing");break;
            case "5":state=tr("已停止","Stopped");break;
            default:state=tr("状态未知","Unknown status");
        }
        String jobs=info.get("queued-job-count",0);
        String name=info.get("printer-make-and-model",0);
        add(results,text(name.isEmpty()?info.endpoint:name,16,INK,true),-1,-2,0,0);
        add(results,text(state+(jobs.isEmpty() ? "" : tr(" · 队列任务 "," · Jobs queued: ")+jobs),15,BLUE,true),-1,-2,6,0);
        for(String reason:info.all("printer-state-reasons"))
            if(!reason.equals("none")) add(results,text(reasonLabel(reason),14,0xffa14921,false),-1,-2,4,0);
        String message=info.get("printer-state-message",0);
        if(!message.isEmpty()) add(results,text(message,13,MUTED,false),-1,-2,4,0);
        add(results,text(tr("墨水、碳粉与其他耗材","Ink, toner and other supplies"),15,INK,true),-1,-2,14,0);
        List<PrinterStatus.Supply> supplies=info.supplies();
        if(supplies.isEmpty()) add(results,text(tr("设备未提供耗材余量","No supply levels reported by this device"),14,MUTED,false),-1,-2,6,0);
        int i=0;
        for(PrinterStatus.Supply supply:supplies){
            i++;
            String label=!supply.name.isEmpty() ? supply.name : !supply.color.isEmpty() ? supply.color : tr("耗材 ","Supply ")+i;
            LinearLayout line=row(false);
            add(line,text(supplyLabel(label),14,INK,false),0,-2,0,1);
            add(line,text(supply.percent<0 ? tr("未提供","Unknown") : supply.percent+"%",14,INK,true),-2,-2,4,0);
            add(results,line,-1,-2,9,0);
            if(supply.percent>=0){
                ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
                int color=BLUE;
                if(supply.color.matches("#[A-Fa-f0-9]{6}")) color=Color.parseColor(supply.color);
                bar.setProgressTintList(android.content.res.ColorStateList.valueOf(color));
                bar.setMax(100);bar.setProgress(supply.percent);
                add(results,bar,-1,14,2,0);
            }
        }
    }

    private void devices(){
        LinearLayout v=row(true); v.setPadding(dp(20),dp(8),dp(20),0);
        EditText ip=new EditText(this); ip.setText(address); ip.setHint(tr("扫描仪 IP 或 IP:端口","Scanner IP or IP:port")); ip.setSingleLine();
        ip.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        add(v,ip,-1,52,0,0);
        TextView hint=text(tr("正在查找局域网设备，也可手动输入 IP。","Finding devices. You can also enter an IP address."),13,MUTED,false);
        add(v,hint,-1,-2,6,0);
        ScrollView scroll=new ScrollView(this); LinearLayout found=row(true);
        scroll.addView(found); add(v,scroll,-1,138,6,0);
        AlertDialog d=new AlertDialog.Builder(this).setTitle(tr("连接扫描仪","Connect scanner")).setView(v)
            .setNegativeButton(tr("取消","Cancel"),null).setPositiveButton(tr("检测并连接","Connect"),null).create();
        Set<String> seen=new HashSet<>();
        Map<String,Button> remembered=new HashMap<>();
        for(String saved:new TreeSet<>(prefs.getStringSet("saved",Collections.emptySet()))){
            String title=prefs.getString(profilePrefix(saved)+"name",tr("扫描仪","Scanner"));
            Button entry=button(tr("已保存 · ","Saved · ")+title+"\n"+saved,false,()->ip.setText(saved));
            remembered.put(saved,entry);
            add(found,entry,-1,56,5,0);
        }
        Discovery search=new Discovery((NsdManager)getSystemService(NSD_SERVICE),(name,addr)->{
            if(!d.isShowing() || !seen.add(addr)) return;
            hint.setText(tr("点击设备填入地址，然后检测并连接。","Tap a device, then tap Connect."));
            Button known=remembered.get(addr);
            if(known!=null) known.setText(tr("已发现 · ","Found · ")+name+"\n"+addr);
            else add(found,button(name+"\n"+addr,false,()->ip.setText(addr)),-1,56,5,0);
        });
        discovery=search;
        d.setOnDismissListener(x->{search.stop();if(discovery==search) discovery=null;});
        d.show();
        d.getButton(-1).setOnClickListener(vw->{
            String addr=ip.getText().toString().trim().replaceFirst(":80$","");
            try {
                Escl client=new Escl(addr);
                d.dismiss();
                busy=true;status(tr("正在检测扫描仪…","Checking scanner…"),BLUE);
                worker.execute(()->{
                    try {
                        Element caps=client.capabilities();
                        String name=Escl.text(caps,"MakeAndModel");
                        ui(()->{
                            if(!addr.equals(address)){
                                if(!address.isEmpty()) restoreProfile("",false);
                                restoreProfile(addr,true);
                            }
                            address=addr;model=name.isEmpty() ? tr("eSCL 扫描仪","eSCL scanner") : name;
                            if(!prefs.contains(profilePrefix(addr)+"platen") &&
                                caps.getElementsByTagNameNS("*","PlatenInputCaps").getLength()>0 &&
                                caps.getElementsByTagNameNS("*","AdfDuplexInputCaps").getLength()==0 &&
                                caps.getElementsByTagNameNS("*","AdfSimplexInputCaps").getLength()==0) platen=true;
                            saveProfile();
                            busy=false;
                            try {
                                Escl.settings(caps,job(duplex));
                                status(tr("设备已连接，请核对扫描设置并放入纸张。","Connected. Check your settings and load the original."),GREEN);
                            } catch(IOException e){status(e.getMessage(),0xffa14921);}
                        });
                    } catch(Exception e) { fail(e); }
                });
            } catch(IOException e) {ip.setError(e.getMessage());}
        });
        search.start();
        v.postDelayed(()->{
            search.stop();
            if(seen.isEmpty()) hint.setText(remembered.isEmpty() ? tr("未发现设备，请核对 Wi-Fi 或手动输入扫描仪 IP。","No device found. Check Wi-Fi or enter the scanner IP.") :
                tr("未发现在线设备，可选择已保存的地址重新检测。","No devices found. Try a saved address."));
        },10000);
    }
    ScanOptions job(boolean both){
        return new ScanOptions(a3,platen,both,high?300:200,tone,deskew,crop);
    }
    String[] tones(){return new String[]{tr("彩色","Color"),tr("灰度","Gray"),tr("黑白","B&W")};}
    String processing(){
        return tones()[tone.ordinal()]+(deskew ? tr(" · 纠偏"," · Deskew") : "")+(crop ? tr(" · 裁切"," · Crop") : "");
    }
    RadioGroup choices(String one,String two,boolean second){
        return choices(new String[]{one,two},second?1:0);
    }
    RadioGroup choices(String[] labels,int selectedIndex){
        RadioGroup group=new RadioGroup(this);
        group.setOrientation(LinearLayout.HORIZONTAL);
        for(String s:labels) {
            RadioButton b=new RadioButton(this); b.setText(s);b.setId(View.generateViewId());
            b.setTextSize(14);b.setPadding(0,0,0,0);
            group.addView(b,new RadioGroup.LayoutParams(0,dp(48),1));
        }
        group.check(group.getChildAt(selectedIndex).getId());
        return group;
    }
    boolean second(RadioGroup group){return group.getCheckedRadioButtonId()==group.getChildAt(1).getId();}
    private void configure(){
        LinearLayout content=row(true);content.setPadding(dp(18),dp(8),dp(18),0);
        ScrollView scroll=new ScrollView(this);scroll.addView(content);
        RadioGroup paper=choices("A4","A3",a3), sides=choices(tr("单面","Simplex"),tr("双面","Duplex"),duplex),
            resolution=choices("200 dpi","300 dpi",high);
        RadioGroup source=choices(tr("进纸器","Feeder"),tr("玻璃平台","Flatbed"),platen);
        RadioGroup colors=choices(tones(),tone.ordinal());
        content.addView(text(tr("扫描来源","Source"),14,INK,true));content.addView(source);
        content.addView(sides);content.addView(paper);content.addView(resolution);
        content.addView(text(tr("颜色模式","Color mode"),14,INK,true));content.addView(colors);
        CheckBox rotate=new CheckBox(this);rotate.setText(tr("背面旋转 180°","Rotate back sides 180°"));
        rotate.setEnabled(duplex);rotate.setChecked(flip);content.addView(rotate);
        Runnable showSource=()->{
            sides.setVisibility(second(source)?View.GONE:View.VISIBLE);
            rotate.setVisibility(second(source)?View.GONE:View.VISIBLE);
        };
        showSource.run();source.setOnCheckedChangeListener((p,id)->showSource.run());
        paper.setOnCheckedChangeListener((p,id)->rotate.setChecked(!second(p)));
        sides.setOnCheckedChangeListener((p,id)->rotate.setEnabled(second(p)));
        CheckBox straighten=new CheckBox(this);straighten.setText(tr("自动纠偏","Auto deskew"));straighten.setChecked(deskew);
        CheckBox trim=new CheckBox(this);trim.setText(tr("自动裁切空白边缘","Trim blank margins"));trim.setChecked(crop);
        content.addView(straighten);content.addView(trim);
        content.addView(text(tr("仅应用于新扫描。答题卡建议关闭裁切以保留定位点。灰度和黑白可由手机转换。","For new scans only. Keep cropping off for answer sheets with alignment marks. Gray and B&W can be converted locally."),13,MUTED,false));
        new AlertDialog.Builder(this).setTitle(tr("扫描设置","Settings")).setView(scroll).setNegativeButton(tr("取消","Cancel"),null)
            .setPositiveButton(tr("保存","Save"),(d,w)->{
                a3=second(paper); duplex=second(sides); high=second(resolution); flip=rotate.isChecked();
                platen=second(source);deskew=straighten.isChecked();crop=trim.isChecked();
                tone=ScanOptions.Tone.values()[colors.indexOfChild(colors.findViewById(colors.getCheckedRadioButtonId()))];
                saveProfile();
                status(tr("设置已保存，开始扫描前会检查设备能力。","Settings saved. Device capabilities will be checked before scanning."),BLUE);
            }).show();
    }

    void ui(Runnable action){runOnUiThread(()->{ if(!isDestroyed() && !isFinishing()) action.run(); });}
    void added(Batch snapshot){
        ui(()->{
            batch=snapshot; adapter.notifyDataSetChanged();
            status((scanning!=null ? tr("扫描中","Scanning") : tr("导入中","Importing"))+tr("，当前共 "," · ")+batch.items.size()+tr(" 页"," pages"),BLUE);
        });
    }
    void finishJob(int before,boolean scan){
        ui(()->{
            int n=batch.items.size()-before;
            busy=false;scanning=null;stopping=false;
            boolean missing=scan && !platen && duplex && n%2!=0;
            status((scan ? tr("扫描","Scan") : tr("导入","Import"))+tr("完成，新增 "," complete. Added ")+n+tr(" 页。"," pages. ")+
                (missing ? tr("正反面数量不一致，请核对漏页。","Side count mismatch. Check for missing pages.") : tr("已保存在本机。","Saved locally.")),missing ? 0xffa14921 : GREEN);
        });
    }
    void fail(Exception ex){
        ui(()->{
            String reason=ex instanceof SocketTimeoutException ? tr("连接超时，请检查网络和设备状态","Connection timed out. Check the network and device") :
                ex instanceof SocketException ? tr("无法连接，请检查 Wi-Fi、扫描仪 IP 和 eSCL 服务","Check Wi-Fi, scanner IP and eSCL service") :
                ex instanceof IOException && ex.getMessage()!=null ? ex.getMessage() : tr("处理失败，请检查设备或文件格式","Check the device or file format");
            busy=false;scanning=null;
            status((stopping ? tr("已停止","Stopped") : reason)+(batch.items.isEmpty() ? tr("。",".") : tr("。已保存的页面仍可查看。",". Your saved pages are still available.")),0xffa14921);
            stopping=false;
        });
    }
    private void scan(){
        if(scanning!=null) {
            stopping=true;status(tr("正在停止扫描…","Stopping scan…"),BLUE); scanning.cancel(); return;
        }
        if(address.isEmpty()) {devices();return;}
        if(batch.items.size()>=Escl.MAX_PAGES){toast(tr("本批已达 500 页，请先导出并清空","500 pages reached. Export and clear this batch."));return;}
        ScanOptions settings=job(duplex);
        new AlertDialog.Builder(this).setTitle(tr("确认扫描","Confirm scan")).setMessage(model+"\n"+summary.getText()+"\n\n"+
            (platen ? tr("原稿朝下对齐玻璃平台定位角。每次扫描一页，换页再扫可继续追加。","Place the original face down at the alignment corner. Scan once per page to append more pages.") :
            tr("请将纸张居中放入进纸器。扫描全部纸张，新增页面会追加到当前列表。","Center the originals in the feeder. All pages will be appended.")))
            .setNegativeButton(tr("取消","Cancel"),null).setPositiveButton(tr("开始扫描","Scan"),(d,w)->{
                try {
                    Escl client=new Escl(address);
                    scanning=client;busy=true;stopping=false;status(tr("正在连接扫描仪…","Connecting to scanner…"),BLUE);
                    int before=batch.items.size();
                    worker.execute(()->{
                        try {
                            client.scan(settings,new File(getCacheDir(),"scan.tmp"),
                                (path,n)->pages.addScan(path,n,settings,flip,this::added));
                            finishJob(before,true);
                        } catch(Exception e){ fail(e); }
                        catch(OutOfMemoryError e){fail(new IOException(tr("内存不足，请切换 200 dpi","Low memory. Try 200 dpi")));}
                    });
                } catch(IOException e){fail(e);}
            }).show();
    }

    private void pick(){
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/*","application/pdf"})
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        try { startActivityForResult(intent,1); }
        catch(ActivityNotFoundException e){toast(tr("系统未安装文件选择器","No file picker installed"));}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==SAVE_PDF || request==SAVE_JPEG || request==SAVE_FOLDER) {
            if(result==RESULT_OK && data!=null && data.getData()!=null && !busy && !batch.items.isEmpty())
                exportPages(request,data.getData());
            return;
        }
        if(request!=1 || result!=RESULT_OK || data==null || busy) return;
        ArrayList<Uri> uris=new ArrayList<>();
        ClipData list=data.getClipData();
        if(list!=null) {
            for(int i=0;i<list.getItemCount();i++) uris.add(list.getItemAt(i).getUri());
        } else if(data.getData()!=null) uris.add(data.getData());
        int before=batch.items.size();
        busy=true;status(tr("正在导入文件…","Importing…"),BLUE);
        worker.execute(()->{
            try {
                for(Uri uri:uris) {
                    if(uri==null || !"content".equals(uri.getScheme())) throw new IOException(tr("文件来源无效","Invalid file source"));
                    pages.importFile(uri,new File(getCacheDir(),"import.tmp"),this::added);
                }
                finishJob(before,false);
            } catch(Exception e){fail(e);}
            catch(OutOfMemoryError e){fail(new IOException(tr("文件过大，请分批导入","File too large. Import in smaller batches")));}
        });
    }

    private String batchName(){
        return "Scan-"+new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",Locale.ROOT).format(new Date());
    }
    private void saveAs(boolean asPdf){
        int request=asPdf ? SAVE_PDF : batch.items.size()==1 ? SAVE_JPEG : SAVE_FOLDER;
        Intent choose;
        if(request==SAVE_FOLDER) {
            choose=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            toast(tr("请选择保存位置，应用会新建文件夹，每页保存一张 JPG","Choose a location. A new folder will contain one JPG per page."));
        } else {
            choose=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(asPdf ? "application/pdf" : "image/jpeg")
                .putExtra(Intent.EXTRA_TITLE,batchName()+(asPdf ? ".pdf" : ".jpg"));
        }
        try { startActivityForResult(choose,request); }
        catch(ActivityNotFoundException e){toast(tr("未找到系统文件选择器","File picker unavailable"));}
    }
    private OutputStream stream(Uri uri) throws IOException {
        OutputStream out=getContentResolver().openOutputStream(uri,"w");
        if(out==null) throw new IOException(tr("无法写入所选位置","Cannot write to this location"));
        return out;
    }
    private Uri create(Uri parent,String type,String name) throws IOException {
        Uri doc=DocumentsContract.createDocument(getContentResolver(),parent,type,name);
        if(doc==null) throw new IOException(tr("无法创建文件","Cannot create file"));
        return doc;
    }
    private void exportPages(int request,Uri destination){
        File[] files=batch.items.toArray(new File[0]);
        boolean large=a3;
        busy=true;status(tr("正在保存 ","Saving ")+files.length+tr(" 页…"," pages…"),BLUE);
        worker.execute(()->{
            int saved=0;
            try {
                if(!"content".equals(destination.getScheme())) throw new IOException(tr("保存位置无效","Invalid location"));
                if(request==SAVE_FOLDER) {
                    Uri parent=DocumentsContract.buildDocumentUriUsingTree(destination,DocumentsContract.getTreeDocumentId(destination));
                    Uri folder=create(parent,DocumentsContract.Document.MIME_TYPE_DIR,batchName());
                    for(int i=0;i<files.length;i++) {
                        Uri child=create(folder,"image/jpeg",ScanExport.filename(i));
                        try(OutputStream out=stream(child)) { ScanExport.copy(files[i],out); }
                        catch(Exception e) {
                            try { DocumentsContract.deleteDocument(getContentResolver(),child); } catch(Exception ignored) {}
                            throw e;
                        }
                        int done=++saved;
                        ui(()->status(tr("正在保存图片  ","Saving images  ")+done+" / "+files.length,BLUE));
                    }
                } else {
                    try(OutputStream out=stream(destination)) {
                        if(request==SAVE_PDF)
                            ScanExport.pdf(files,out,large,n->ui(()->status(tr("正在保存 PDF  ","Saving PDF  ")+n+" / "+files.length,BLUE)));
                        else ScanExport.copy(files[0],out);
                    }
                }
                ui(()->{
                    busy=false;
                    status(request==SAVE_PDF ? tr("已保存 PDF，共 ","Saved PDF · ")+files.length+tr(" 页。"," pages. ") :
                        tr("已保存 ","Saved ")+files.length+tr(" 张 JPG 图片。"," JPG files."),GREEN);
                });
            } catch(Exception e) {
                int completed=saved;
                ui(()->{
                    busy=false;
                    status(tr("保存未完成。","Export incomplete. ")+(completed>0 ? tr("已保存 ","Saved ")+completed+tr(" 张。"," files. ") : "")+
                        tr("请检查权限和剩余空间，应用内原件已保留。","Check permissions and free space. Originals are safe."),0xffa14921);
                });
            }
        });
    }
    String pageLabel(int page){
        String side=Batch.side(batch.items.get(page));
        return tr("第 ","Page ")+(page+1)+tr(" 页","")+(side.isEmpty() ? "" : side.equals("A") ? tr(" · 正面"," · Front") : tr(" · 背面"," · Back"));
    }
    void selectPage(int page){
        selected=page;
        adapter.notifyDataSetChanged();
        update();
    }

    interface Change { Batch run() throws IOException; }
    private void change(Change operation,int focus,String done){
        busy=true;
        status(tr("正在保存页面调整…","Saving changes…"),BLUE);
        worker.execute(()->{
            try {
                Batch next=operation.run();
                ui(()->{
                    batch=next;
                    busy=false;
                    cache.evictAll();
                    selectPage(Math.min(focus,batch.items.size()-1));
                    if(selected>=0 && (selected<grid.getFirstVisiblePosition() || selected>grid.getLastVisiblePosition()))
                        grid.setSelection(selected);
                    status(done,GREEN);
                });
            } catch(Exception e){fail(e);}
            catch(OutOfMemoryError e){fail(new IOException(tr("可用内存不足，未修改原页","Low memory. Original pages retained")));}
        });
    }

    private void deletePage(){
        int page=selected,s=batch.sheet(page);
        boolean pair=batch.sheets.get(s).size()==2;
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(tr("删除","Delete ")+pageLabel(page)+tr("？","?"))
            .setMessage(pair ? tr("可以只删除当前面，或一起删除第 ","Delete this side or both sides of sheet ")+(s+1)+tr(" 张的正反面。已导出的文件不受影响。",". Exported files are safe.") :
                tr("只删除应用内的这一页，已导出的文件不受影响。","Only this local copy will be deleted. Exported files are safe."))
            .setNegativeButton(tr("取消","Cancel"),null)
            .setPositiveButton(pair ? tr("仅删此面","This side") : tr("删除","Delete"),(d,w)->
                change(()->pages.remove(page,false),page,tr("已删除当前页","Page deleted")));
        if(pair) dialog.setNeutralButton(tr("整张删除","Both sides"),(d,w)->
            change(()->pages.remove(page,true),batch.first(s),tr("已删除正反两面","Both sides deleted")));
        dialog.show();
    }

    private void rotatePage(){
        int page=selected;
        boolean pair=batch.sheets.get(batch.sheet(page)).size()==2;
        LinearLayout list=row(true);list.setPadding(dp(18),0,dp(18),dp(10));
        CheckBox both=new CheckBox(this);both.setText(tr("同时旋转这张纸的正反面","Rotate both sides"));
        if(pair) list.addView(both);
        ScrollView scroll=new ScrollView(this);scroll.addView(list);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(tr("旋转","Rotate ")+pageLabel(page))
            .setView(scroll).setNegativeButton(tr("取消","Cancel"),null).create();
        for(int angle:new int[]{90,-90,180}) {
            String title=angle==90 ? tr("向右 90°","Right 90°") : angle==-90 ? tr("向左 90°","Left 90°") : tr("旋转 180°","Rotate 180°");
            add(list,button(title,false,()->{
                boolean whole=both.isChecked();
                dialog.dismiss();
                change(()->pages.rotate(page,whole,angle),page,whole ? tr("已旋转正反两面","Both sides rotated") : tr("已旋转当前页","Page rotated"));
            }),-1,46,6,0);
        }
        dialog.show();
    }

    private void rescan(){
        if(address.isEmpty()){devices();return;}
        int s=batch.sheet(selected);
        String number=tr("第 ","Sheet ")+(s+1)+tr(" 张","");
        new AlertDialog.Builder(this).setTitle(tr("补扫一张纸","Rescan one sheet"))
            .setItems(new String[]{tr("原位替换","Replace ")+(platen ? pageLabel(selected) : number),
                tr("插入到"+number+"之前","Insert before "+number),tr("插入到"+number+"之后","Insert after "+number)},
                (d,w)->startRescan(w==2 ? s+1 : s,w!=0))
            .setNegativeButton(tr("取消","Cancel"),null).show();
    }

    private void startRescan(int sheet,boolean insert){
        ScanOptions settings=job(insert ? duplex : batch.sheets.get(sheet).size()==2);
        Rescan replacement=new Rescan(batch,sheet,insert,settings.duplex,flip,
            (file,side,rotate)->pages.prepareScan(file,side,rotate,settings),
            platen && !insert ? selected-batch.first(sheet) : -1);
        if(insert && batch.items.size()+(settings.duplex ? 2 : 1)>Escl.MAX_PAGES){
            toast(tr("插入后会超过 500 页，请先导出","This would exceed 500 pages. Export first."));return;
        }
        int page=insert ? (sheet==batch.sheets.size() ? batch.items.size() : batch.first(sheet)) : selected;
        String mode=platen ? tr("玻璃平台","Flatbed") : replacement.duplex ? tr("双面扫描","Duplex")+(flip ? tr("，背面旋转 180°",", rotate back 180°") : tr("，背面不旋转",", keep back orientation")) :
            tr("单面扫描，请将要扫描的面按正面放置","Simplex. Load the required side as the front.");
        new AlertDialog.Builder(this).setTitle((insert ? tr("插入为第 ","Insert as sheet ") : tr("补扫第 ","Rescan sheet "))+(sheet+1)+tr(" 张",""))
            .setMessage(model+"\n"+(a3 ? "A3" : "A4")+" · "+(high ? "300" : "200")+" dpi · "+mode+"\n"+processing()+"\n\n"+
                (platen ? tr("原稿朝下对齐玻璃平台定位角。确认后","Place the original face down at the guide. Confirm to ") : tr("进纸器中请只放这一张纸。扫描后先核对，确认后","Load just one sheet. Review and confirm to "))+
                (insert ? tr("插入新页，原件保留。","insert without removing any pages.") : replacement.duplex ? tr("替换正反两面。","replace both sides.") : tr("替换当前页。","replace this page.")))
            .setNegativeButton(tr("取消","Cancel"),null).setPositiveButton(tr("开始补扫","Rescan"),(d,w)->{
                try {
                    Escl client=new Escl(address);
                    scanning=client;busy=true;stopping=false;
                    status(tr("正在补扫第 ","Rescanning sheet ")+(replacement.sheet+1)+tr(" 张，原页已保留。",". Originals retained."),BLUE);
                    worker.execute(()->{
                        ArrayList<Bitmap> images=new ArrayList<>();
                        try {
                            client.scan(settings,new File(getCacheDir(),"scan.tmp"),replacement);
                            for(File f:replacement.preview()) images.add(Pages.decode(f,1200));
                            runOnUiThread(()->{
                                if(isDestroyed() || isFinishing() || stopping){
                                    replacement.close();
                                    for(Bitmap image:images) image.recycle();
                                    if(!isDestroyed() && !isFinishing()) fail(new IOException(tr("已停止补扫","Rescan stopped")));
                                    return;
                                }
                                review(replacement,page,images);
                            });
                        } catch(Exception | OutOfMemoryError e){
                            replacement.close();
                            for(Bitmap image:images) image.recycle();
                            fail(e instanceof Exception ? (Exception)e : new IOException(tr("内存不足，请切换 200 dpi","Low memory. Try 200 dpi")));
                        }
                    });
                } catch(IOException e){fail(e);}
            }).show();
    }

    private void review(Rescan scan,int page,List<Bitmap> images){
        scanning=null;
        status(tr("请核对补扫内容，确认后才会保存。","Review and confirm to save."),BLUE);
        LinearLayout content=row(true);
        content.setPadding(dp(16),dp(6),dp(16),0);
        int height=Math.min(340,Math.max(135,getResources().getConfiguration().screenHeightDp-260));
        LinearLayout previews=row(false);
        for(int i=0;i<images.size();i++){
            LinearLayout column=row(true);
            TextView name=text(scan.duplex ? (i==0 ? tr("新正面","New front") : tr("新背面","New back")) : tr("新页面","New page"),14,INK,true);
            name.setGravity(Gravity.CENTER);
            add(column,name,-1,34,0,0);
            ImageView image=new ImageView(this);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);image.setImageBitmap(images.get(i));
            Bitmap bitmap=images.get(i);
            image.setOnClickListener(v->{
                Dialog zoomed=new Dialog(this,android.R.style.Theme_Material_NoActionBar);
                LinearLayout frame=row(true);inset(frame);
                ZoomImage zoom=new ZoomImage(this);
                zoom.show(bitmap);
                add(frame,zoom,-1,0,0,1);
                add(frame,button(tr("返回核对","Back to review"),true,zoomed::dismiss),-1,48,8,0);
                zoomed.setContentView(frame);zoomed.show();
            });
            add(column,image,-1,height,0,0);
            add(previews,column,0,-2,i==0 ? 0 : 6,1);
        }
        add(content,previews,-1,-2,0,0);
        add(content,text(tr("点图放大核对。","Tap to zoom. ")+(scan.insert ? tr("原有页面会保留。","Existing pages will be kept.") : tr("确认替换后无法撤销。","Replacement cannot be undone.")),13,MUTED,false),-1,-2,8,0);
        ScrollView scroll=new ScrollView(this);scroll.addView(content);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(tr("核对第 ","Review sheet ")+(scan.sheet+1)+tr(" 张",""))
            .setView(scroll).setNegativeButton(tr("取消","Cancel"),null).setPositiveButton(scan.insert ? tr("确认插入","Insert") : tr("确认替换","Replace"),null).create();
        dialog.setOnDismissListener(d->{
            scan.close();
            if(!isFinishing() && !isDestroyed()){
                busy=false;status(tr("已取消补扫，原页未变。","Rescan cancelled. Originals retained."),MUTED);
            }
        });
        dialog.show();
        dialog.getButton(-1).setOnClickListener(v->{
            dialog.setOnDismissListener(null);
            dialog.dismiss();
            change(()->{try(Rescan pending=scan){return pages.confirm(pending);}},page,
                (scan.insert ? tr("已插入第 ","Inserted sheet ") : tr("已原位替换第 ","Replaced sheet "))+(scan.sheet+1)+tr(" 张，其他页面未变。",". Other pages unchanged."));
        });
    }

    private void moveSheet(int from,int to){
        if(from==to) return;
        int start=batch.first(from),length=batch.sheets.get(from).size();
        int target=from<to ? batch.first(to)+batch.sheets.get(to).size()-length : batch.first(to);
        int offset=selected-start;
        change(()->pages.move(from,to),target+offset,tr("已移至第 ","Moved to sheet ")+(to+1)+tr(" 张",""));
    }
    private void movePage(){chooseSheet(true);}
    private void chooseSheet(boolean move){
        int from=batch.sheet(selected),count=batch.sheets.size();
        if(count==1){toast(tr("当前只有一张","Only one sheet"));return;}
        EditText number=new EditText(this);
        number.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        number.setHint(tr("目标张号（1 到 ","Target sheet (1–")+count+tr("）",")"));
        number.setText(String.valueOf(from+1));number.selectAll();
        AlertDialog d=new AlertDialog.Builder(this).setTitle(move ? tr("移动第 ","Move sheet ")+(from+1)+tr(" 张","") : tr("按张号定位","Go to sheet"))
            .setMessage((move ? tr("双面件的正反面会一起移动。","Both sides move together. ") : tr("双面件正反两页算一张。","Both sides count as one sheet. "))+tr("请输入 1 到 ","Enter a sheet number from 1 to ")+count+tr(" 之间的张号。","."))
            .setView(number).setNegativeButton(tr("取消","Cancel"),null).setPositiveButton(move ? tr("移动","Move") : tr("定位","Go to"),null).show();
        d.getButton(-1).setOnClickListener(v->{
            int target=0;
            try {target=Integer.parseInt(number.getText().toString());} catch(NumberFormatException ignored){}
            if(target<1 || target>count){number.setError(tr("请输入 1 到 ","Enter a sheet number from 1 to ")+count);return;}
            d.dismiss();
            if(move) moveSheet(from,target-1);
            else {selectPage(batch.first(target-1));grid.setSelection(selected);}
        });
    }

    private void installDrag(GridView view){
        // Private token keeps drags local to this grid. Never expose document URIs.
        Object token=new Object();
        view.setOnItemLongClickListener((parent,tile,i,id)->{
            if(busy) return false;
            selectPage(i);
            if(batch.sheets.size()==1) return true;
            return tile.startDragAndDrop(ClipData.newPlainText("page",""),new View.DragShadowBuilder(tile),token,0);
        });
        view.setOnDragListener(new View.OnDragListener(){
            int direction;
            View target;
            void highlight(View tile){
                if(target==tile) return;
                if(target!=null) target.setAlpha(1);
                target=tile;
                if(target!=null) target.setAlpha(.48f);
            }
            final Runnable scroll=new Runnable(){
                public void run(){
                    if(direction!=0 && view.isAttachedToWindow() && grid==view && view.canScrollVertically(direction)){
                        highlight(null);
                        view.scrollListBy(direction*dp(10));
                        view.postDelayed(this,30);
                    }
                }
            };
            void stop(){view.removeCallbacks(scroll);direction=0;highlight(null);}
            @Override public boolean onDrag(View v,DragEvent e){
                if(e.getLocalState()!=token) return false;
                int action=e.getAction();
                if(action==DragEvent.ACTION_DRAG_ENDED || action==DragEvent.ACTION_DRAG_EXITED){
                    stop();return true;
                }
                if(busy || selected<0 || view!=grid) {stop();return false;}
                if(action==DragEvent.ACTION_DRAG_LOCATION || action==DragEvent.ACTION_DROP){
                    int pos=view.pointToPosition((int)e.getX(),(int)e.getY());
                    if(action==DragEvent.ACTION_DROP){
                        stop();
                        if(pos<0) return false;
                        moveSheet(batch.sheet(selected),batch.sheet(pos));
                    } else {
                        highlight(pos<0 ? null : view.getChildAt(pos-view.getFirstVisiblePosition()));
                        int next=e.getY()<dp(32) ? -1 : e.getY()>view.getHeight()-dp(32) ? 1 : 0;
                        if(next!=direction){
                            direction=next;view.removeCallbacks(scroll);
                            if(next!=0) view.postDelayed(scroll,150);
                        }
                    }
                }
                return true;
            }
        });
    }

    private void clearPages(){
        new AlertDialog.Builder(this).setTitle(tr("清空 ","Clear ")+batch.items.size()+tr(" 页？"," pages?"))
            .setMessage(tr("将删除应用内的所有扫描页和导入副本。请先保存图片或 PDF。已导出的文件和手机里的源文件不受影响。","This deletes all local page copies. Export first. Your original files and exports are safe."))
            .setNegativeButton(tr("取消","Cancel"),null).setPositiveButton(tr("清空","Clear"),(d,w)->{
                change(pages::clear,-1,tr("页面已清空","Pages cleared"));
            }).show();
    }
    private void printPages(){
        PrintManager manager=(PrintManager)getSystemService(PRINT_SERVICE);
        if(manager==null) {toast(tr("当前系统没有打印服务","Print service unavailable"));return;}
        PrintAttributes attrs=new PrintAttributes.Builder().setMediaSize(a3 ? PrintAttributes.MediaSize.ISO_A3 :
            PrintAttributes.MediaSize.ISO_A4).setColorMode(PrintAttributes.COLOR_MODE_COLOR).build();
        busy=true;status(tr("请在系统打印窗口选择打印机或保存为 PDF。","Choose a printer or save as PDF in the system dialog."),BLUE);
        try {
            Pages.PrintJob job=new Pages.PrintJob(this,batch.items,()->ui(()->{
                busy=false; status(tr("已返回页面预览，扫描件保留在本机。","Back to preview. Scans are saved locally."),MUTED);
            }));
            if(manager.print(tr("纸渡扫描件","ScanFerry document"),job,attrs)==null) throw new IllegalStateException();
        } catch(RuntimeException e) {busy=false;status(tr("打印服务不可用，请检查系统打印设置。","Printing unavailable. Check system print settings."),0xffa14921);}
    }
    private class Tiles extends BaseAdapter {
        @Override public int getCount(){return batch.items.size();}
        @Override public File getItem(int i){return batch.items.get(i);}
        @Override public long getItemId(int i){return i;}
        @Override public View getView(int index,View reuse,ViewGroup parent){
            LinearLayout tile=(LinearLayout)reuse;
            if(tile==null){
                tile=row(true);
                tile.setPadding(dp(5),dp(6),dp(5),0);
                ImageView iv=new ImageView(MainActivity.this);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                add(tile,iv,-1,130,0,0);
                TextView caption=text("",12,INK,false); caption.setGravity(Gravity.CENTER);
                add(tile,caption,-1,28,0,0);
            }
            File file=getItem(index);
            boolean paired=selected>=0 && batch.sheet(selected)==batch.sheet(index);
            GradientDrawable background=box(paired ? PALE : BG,9);
            if(paired) background.setStroke(dp(selected==index ? 2 : 1),selected==index ? BLUE : 0xff78bfb6);
            tile.setBackground(background);
            ImageView iv=(ImageView)tile.getChildAt(0);
            TextView label=(TextView)tile.getChildAt(1);
            label.setText(pageLabel(index));
            label.setTextColor(selected==index ? BLUE : INK);
            iv.setTag(file);
            Bitmap thumb=cache.get(file.getName());
            iv.setImageBitmap(thumb);
            if(thumb==null) thumbnails.execute(()->{
                try {
                    Bitmap loaded=Pages.decode(file,480);
                    ui(()->{
                        if(index>=batch.items.size() || batch.items.get(index)!=file) return;
                        cache.put(file.getName(),loaded);
                        if(iv.getTag()==file) iv.setImageBitmap(loaded);
                    });
                } catch(IOException e){ui(()->{if(iv.getTag()==file)label.setText(tr("读取失败","Read failed"));});}
            });
            return tile;
        }
    }
    private void preview(int position){
        Dialog d=new Dialog(this,android.R.style.Theme_Material_NoActionBar);
        LinearLayout frame=row(true); inset(frame); frame.setBackgroundColor(0xff102039);
        frame.setPadding(dp(10),dp(10),dp(10),dp(10));
        TextView label=text("",16,WHITE,true);label.setGravity(Gravity.CENTER);
        add(frame,label,-1,48,0,0);
        ZoomImage zoom=new ZoomImage(this);
        add(frame,zoom,-1,0,0,1);
        TextView tip=text(tr("双指缩放  ·  拖动查看  ·  双击还原","Pinch to zoom · Drag to pan · Double-tap to reset"),13,0xffb9cfea,false);tip.setGravity(Gravity.CENTER);
        add(frame,tip,-1,40,0,0);
        LinearLayout controls=row(false);
        class Viewer {
            int index;
            Button previous,next;
            Future<?> loading;
            void open(int i){
                if(i<0 || i>=batch.items.size()) return;
                index=i;
                label.setText(pageLabel(i)+"    "+(i+1)+" / "+batch.items.size());
                enable(previous,i>0);enable(next,i+1<batch.items.size());
                if(loading!=null) loading.cancel(true);
                File page=batch.items.get(i);
                zoom.show(null);
                loading=details.submit(()->{
                    try {
                        Bitmap image=Pages.decode(page,3508);
                        ui(()->{ if(d.isShowing() && index==i) zoom.show(image); else image.recycle(); });
                    } catch(IOException | OutOfMemoryError e){ui(()->{if(index==i)label.setText(tr("无法读取此页","Cannot read page"));});}
                });
            }
        }
        Viewer viewer=new Viewer();
        viewer.previous=button(tr("上一页","Prev"),false,()->viewer.open(viewer.index-1));
        viewer.next=button(tr("下一页","Next"),false,()->viewer.open(viewer.index+1));
        add(controls,viewer.previous,0,46,0,1);
        if(!busy) add(controls,button(tr("整理","Edit"),false,()->{selectPage(viewer.index);d.dismiss();}),0,46,6,1);
        add(controls,button(tr("返回","Back"),true,d::dismiss),0,46,10,1);
        add(controls,viewer.next,0,46,10,1);
        add(frame,controls,-1,-2,0,0);
        d.setContentView(frame);
        d.setOnDismissListener(v->{
            if(viewer.loading!=null) viewer.loading.cancel(true);
            zoom.show(null);grid.setSelection(viewer.index);
        });
        d.show();viewer.open(position);
    }
    @Override protected void onDestroy(){
        if(discovery!=null) discovery.stop();
        if(scanning!=null) scanning.cancel();
        worker.shutdownNow(); thumbnails.shutdownNow(); details.shutdownNow();
        super.onDestroy();
    }
}

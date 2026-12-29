package io.github.yuxioyr.scanferry;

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
    private SharedPreferences prefs;
    private String address,model;
    private boolean a3,duplex,flip,high,busy,stopping;
    private Escl scanning;
    private Discovery discovery;
    private LinearLayout root;
    private TextView device,summary,notice,total,empty;
    private Button choose,options,start,importBtn,print,clear,jpg,pdf;
    private static final int SAVE_PDF=2,SAVE_JPEG=3,SAVE_FOLDER=4;
    private GridView grid;
    private Tiles adapter;
    private String message="连接同一局域网内的扫描仪，或从手机导入文件。";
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
        pages=new Pages(this);
        prefs=getSharedPreferences("settings",MODE_PRIVATE);
        address=prefs.getString("address","");
        model=prefs.getString("model","");
        a3=prefs.getBoolean("a3",false); duplex=prefs.getBoolean("duplex",true);
        flip=prefs.getBoolean("flip",!a3); high=prefs.getBoolean("high",true);
        if(!address.isEmpty()) message="已记住扫描仪，开始扫描前会检查设备连接。";
        build();
    }
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);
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
        header.setPadding(dp(16),0,dp(16),0);
        ImageView logo=new ImageView(this); logo.setImageResource(R.drawable.logo);
        add(header,logo,34,34,0,0);
        add(header,text("纸渡扫描",19,INK,true),0,-1,9,1);
        importBtn=button("导入文件",false,this::pick);
        add(header,importBtn,88,40,5,0);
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
        choose=button("选择设备",false,this::devices);
        add(line,choose,84,40,6,0); add(card,line,-1,-2,0,0);
        LinearLayout mode=row(false);
        summary=text("",14,MUTED,false);
        add(mode,summary,0,-2,0,1);
        options=button("扫描设置",false,this::configure);
        add(mode,options,84,40,6,0); add(card,mode,-1,-2,8,0);
        start=button("开始扫描",true,this::scan);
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
        clear=button("清空",false,this::clearPages);
        add(bar,clear,62,38,0,0);
        add(panel,bar,-1,42,0,0);
        FrameLayout stage=new FrameLayout(this);
        grid=new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT); grid.setColumnWidth(dp(100));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH); grid.setVerticalSpacing(dp(8));
        grid.setHorizontalSpacing(dp(8));
        grid.setAdapter(adapter=new Tiles());
        grid.setOnItemClickListener((p,v,i,id)->preview(i));
        empty=text("扫描或导入后，所有页面会显示在这里\n点击缩略图可放大查看",14,MUTED,false);
        empty.setGravity(Gravity.CENTER);
        stage.addView(grid); stage.addView(empty); grid.setEmptyView(empty);
        add(panel,stage,-1,0,6,1);
        LinearLayout actions=row(false);
        jpg=button("保存图片",false,()->saveAs(false));
        pdf=button("保存 PDF",true,()->saveAs(true));
        print=button("打印",false,this::printPages);
        add(actions,jpg,0,48,0,1);
        add(actions,pdf,0,48,6,1);
        add(actions,print,0,48,6,.7f);
        add(panel,actions,-1,48,10,0);
        setContentView(root);
        update();
    }
    void enable(View v,boolean on){ v.setEnabled(on); v.setAlpha(on ? 1f : .47f); }
    void update(){
        device.setText(address.isEmpty() ? "尚未选择扫描仪" : model+"\n"+address);
        choose.setText(address.isEmpty() ? "选择设备" : "更换设备");
        summary.setText((a3 ? "A3" : "A4")+"  ·  "+(duplex ? "双面" : "单面")+"  ·  "+(high ? "300" : "200")+" dpi\n彩色"+(duplex ? flip ? "  ·  背面旋转 180°" : "  ·  背面不旋转" : ""));
        total.setText("页面预览    "+pages.items.size()+" 页");
        notice.setText(message); notice.setTextColor(messageColor);
        enable(choose,!busy); enable(options,!busy); enable(importBtn,!busy);
        enable(start,!busy || (scanning!=null && !stopping));
        start.setText(scanning!=null ? stopping ? "正在停止…" : "停止扫描" : duplex ? "开始双面扫描" : "开始单面扫描");
        enable(print,!busy && !pages.items.isEmpty()); enable(clear,!busy && !pages.items.isEmpty());
        enable(jpg,print.isEnabled());enable(pdf,print.isEnabled());
        if(busy) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    void status(String msg,int color){message=msg;messageColor=color;update();}
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    private void devices(){
        LinearLayout v=row(true); v.setPadding(dp(20),dp(8),dp(20),0);
        EditText ip=new EditText(this); ip.setText(address); ip.setHint("扫描仪 IP 或 IP:端口"); ip.setSingleLine();
        ip.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        add(v,ip,-1,52,0,0);
        TextView hint=text("正在查找局域网设备，也可手动输入 IP。",13,MUTED,false);
        add(v,hint,-1,-2,6,0);
        ScrollView scroll=new ScrollView(this); LinearLayout found=row(true);
        scroll.addView(found); add(v,scroll,-1,138,6,0);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("连接扫描仪").setView(v)
            .setNegativeButton("取消",null).setPositiveButton("检测并连接",null).create();
        Set<String> seen=new HashSet<>();
        Discovery search=new Discovery((NsdManager)getSystemService(NSD_SERVICE),(name,addr)->{
            if(!d.isShowing() || !seen.add(addr)) return;
            hint.setText("点击设备填入地址，然后检测并连接。");
            add(found,button(name+"\n"+addr,false,()->ip.setText(addr)),-1,56,5,0);
        });
        discovery=search;
        d.setOnDismissListener(x->{search.stop();if(discovery==search) discovery=null;});
        d.show();
        d.getButton(-1).setOnClickListener(vw->{
            String addr=ip.getText().toString().trim();
            try {
                Escl client=new Escl(addr);
                d.dismiss();
                busy=true;status("正在检测扫描仪…",BLUE);
                worker.execute(()->{
                    try {
                        Element caps=client.capabilities();
                        String name=Escl.text(caps,"MakeAndModel");
                        String check="设备已连接，请将纸张放入进纸器。";
                        try { Escl.settings(caps,a3,duplex,high?300:200); }
                        catch(IOException e) { check=e.getMessage(); }
                        String result=check;
                        ui(()->{
                            address=addr;model=name.isEmpty() ? "eSCL 扫描仪" : name;
                            prefs.edit().putString("address",addr).putString("model",model).apply();
                            busy=false;status(result,result.startsWith("设备已连接") ? GREEN : 0xffa14921);
                        });
                    } catch(Exception e) { fail(e); }
                });
            } catch(IOException e) {ip.setError(e.getMessage());}
        });
        search.start();
        v.postDelayed(()->{
            search.stop();
            if(seen.isEmpty()) hint.setText("未发现设备，请核对 Wi-Fi 或手动输入扫描仪 IP。");
        },10000);
    }
    RadioGroup choices(String one,String two,boolean second){
        RadioGroup group=new RadioGroup(this);
        group.setOrientation(LinearLayout.HORIZONTAL);
        for(String s:new String[]{one,two}) {
            RadioButton b=new RadioButton(this); b.setText(s);b.setId(View.generateViewId());
            group.addView(b,new RadioGroup.LayoutParams(0,dp(48),1));
        }
        group.check(group.getChildAt(second ? 1 : 0).getId());
        return group;
    }
    boolean second(RadioGroup group){return group.getCheckedRadioButtonId()==group.getChildAt(1).getId();}
    private void configure(){
        LinearLayout content=row(true);content.setPadding(dp(18),dp(8),dp(18),0);
        ScrollView scroll=new ScrollView(this);scroll.addView(content);
        RadioGroup paper=choices("A4","A3",a3), sides=choices("单面","双面",duplex),
            resolution=choices("200 dpi","300 dpi",high);
        content.addView(paper);content.addView(sides);content.addView(resolution);
        CheckBox rotate=new CheckBox(this);rotate.setText("背面旋转 180°");
        rotate.setEnabled(duplex);rotate.setChecked(flip);content.addView(rotate);
        paper.setOnCheckedChangeListener((p,id)->rotate.setChecked(!second(p)));
        sides.setOnCheckedChangeListener((p,id)->rotate.setEnabled(second(p)));
        content.addView(text("默认 A4 翻转背面，A3 保持原方向。保留空白页，按纸张居中扫描。",13,MUTED,false));
        new AlertDialog.Builder(this).setTitle("扫描设置").setView(scroll).setNegativeButton("取消",null)
            .setPositiveButton("保存",(d,w)->{
                a3=second(paper); duplex=second(sides); high=second(resolution); flip=rotate.isChecked();
                prefs.edit().putBoolean("a3",a3).putBoolean("duplex",duplex).putBoolean("high",high).putBoolean("flip",flip).apply();
                status("设置已保存，开始扫描前会检查设备能力。",BLUE);
            }).show();
    }

    void ui(Runnable action){runOnUiThread(()->{ if(!isDestroyed() && !isFinishing()) action.run(); });}
    void added(File file){
        ui(()->{
            pages.items.add(file); adapter.notifyDataSetChanged();
            status((scanning!=null ? "扫描中" : "导入中")+"，当前共 "+pages.items.size()+" 页",BLUE);
        });
    }
    void finishJob(int before,boolean scan){
        ui(()->{
            int n=pages.items.size()-before;
            busy=false;scanning=null;stopping=false;
            boolean missing=scan && duplex && n%2!=0;
            status((scan ? "扫描" : "导入")+"完成，新增 "+n+" 页。"+
                (missing ? "正反面数量不一致，请核对漏页。" : "已保存在本机。"),missing ? 0xffa14921 : GREEN);
        });
    }
    void fail(Exception ex){
        ui(()->{
            String reason=ex instanceof SocketTimeoutException ? "连接超时，请检查网络和设备状态" :
                ex instanceof SocketException ? "无法连接，请检查 Wi-Fi、扫描仪 IP 和 eSCL 服务" :
                ex instanceof IOException && ex.getMessage()!=null ? ex.getMessage() : "处理失败，请检查设备或文件格式";
            busy=false;scanning=null;
            status((stopping ? "已停止" : reason)+(pages.items.isEmpty() ? "。" : "。已保存的页面仍可查看。"),0xffa14921);
            stopping=false;
        });
    }
    private void scan(){
        if(scanning!=null) {
            stopping=true;status("正在停止扫描…",BLUE); scanning.cancel(); return;
        }
        if(address.isEmpty()) {devices();return;}
        if(pages.items.size()>=Escl.MAX_PAGES){toast("本批已达 500 页，请先导出并清空");return;}
        new AlertDialog.Builder(this).setTitle("确认扫描").setMessage(model+"\n"+summary.getText()+
            "\n\n请将纸张居中放入进纸器。扫描全部纸张，新增页面会追加到当前列表。")
            .setNegativeButton("取消",null).setPositiveButton("开始扫描",(d,w)->{
                try {
                    Escl client=new Escl(address);
                    scanning=client;busy=true;stopping=false;status("正在连接扫描仪…",BLUE);
                    int before=pages.items.size();
                    worker.execute(()->{
                        try {
                            client.scan(a3,duplex,high?300:200,new File(getCacheDir(),"scan.tmp"),
                                (path,n)->pages.addScan(path,n,duplex,flip,this::added));
                            finishJob(before,true);
                        } catch(Exception e){ fail(e); }
                        catch(OutOfMemoryError e){fail(new IOException("内存不足，请切换 200 dpi"));}
                    });
                } catch(IOException e){fail(e);}
            }).show();
    }

    private void pick(){
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/*","application/pdf"})
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        try { startActivityForResult(intent,1); }
        catch(ActivityNotFoundException e){toast("系统未安装文件选择器");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==SAVE_PDF || request==SAVE_JPEG || request==SAVE_FOLDER) {
            if(result==RESULT_OK && data!=null && data.getData()!=null && !busy && !pages.items.isEmpty())
                exportPages(request,data.getData());
            return;
        }
        if(request!=1 || result!=RESULT_OK || data==null || busy) return;
        ArrayList<Uri> uris=new ArrayList<>();
        ClipData list=data.getClipData();
        if(list!=null) {
            for(int i=0;i<list.getItemCount();i++) uris.add(list.getItemAt(i).getUri());
        } else if(data.getData()!=null) uris.add(data.getData());
        int before=pages.items.size();
        busy=true;status("正在导入文件…",BLUE);
        worker.execute(()->{
            try {
                for(Uri uri:uris) {
                    if(uri==null || !"content".equals(uri.getScheme())) throw new IOException("文件来源无效");
                    pages.importFile(uri,new File(getCacheDir(),"import.tmp"),this::added);
                }
                finishJob(before,false);
            } catch(Exception e){fail(e);}
            catch(OutOfMemoryError e){fail(new IOException("文件过大，请分批导入"));}
        });
    }

    private String batchName(){
        return "Scan-"+new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",Locale.ROOT).format(new Date());
    }
    private void saveAs(boolean asPdf){
        int request=asPdf ? SAVE_PDF : pages.items.size()==1 ? SAVE_JPEG : SAVE_FOLDER;
        Intent choose;
        if(request==SAVE_FOLDER) {
            choose=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            toast("请选择保存位置，应用会新建文件夹，每页保存一张 JPG");
        } else {
            choose=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(asPdf ? "application/pdf" : "image/jpeg")
                .putExtra(Intent.EXTRA_TITLE,batchName()+(asPdf ? ".pdf" : ".jpg"));
        }
        try { startActivityForResult(choose,request); }
        catch(ActivityNotFoundException e){toast("未找到系统文件选择器");}
    }
    private OutputStream stream(Uri uri) throws IOException {
        OutputStream out=getContentResolver().openOutputStream(uri,"w");
        if(out==null) throw new IOException("无法写入所选位置");
        return out;
    }
    private Uri create(Uri parent,String type,String name) throws IOException {
        Uri doc=DocumentsContract.createDocument(getContentResolver(),parent,type,name);
        if(doc==null) throw new IOException("无法创建文件");
        return doc;
    }
    private void exportPages(int request,Uri destination){
        File[] files=pages.items.toArray(new File[0]);
        boolean large=a3;
        busy=true;status("正在保存 "+files.length+" 页…",BLUE);
        worker.execute(()->{
            int saved=0;
            try {
                if(!"content".equals(destination.getScheme())) throw new IOException("保存位置无效");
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
                        ui(()->status("正在保存图片  "+done+" / "+files.length,BLUE));
                    }
                } else {
                    try(OutputStream out=stream(destination)) {
                        if(request==SAVE_PDF)
                            ScanExport.pdf(files,out,large,n->ui(()->status("正在保存 PDF  "+n+" / "+files.length,BLUE)));
                        else ScanExport.copy(files[0],out);
                    }
                }
                ui(()->{
                    busy=false;
                    status(request==SAVE_PDF ? "已保存 PDF，共 "+files.length+" 页。" :
                        "已保存 "+files.length+" 张 JPG 图片。",GREEN);
                });
            } catch(Exception e) {
                int completed=saved;
                ui(()->{
                    busy=false;
                    status("保存未完成。"+(completed>0 ? "已保存 "+completed+" 张。" : "")+
                        "请检查权限和剩余空间，应用内原件已保留。",0xffa14921);
                });
            }
        });
    }
    private void clearPages(){
        new AlertDialog.Builder(this).setTitle("清空 "+pages.items.size()+" 页？")
            .setMessage("将删除应用内的所有扫描页和导入副本。请先保存图片或 PDF。已导出的文件和手机里的源文件不受影响。")
            .setNegativeButton("取消",null).setPositiveButton("清空",(d,w)->{
                try {pages.clear();status("页面已清空",MUTED);}
                catch(IOException e){fail(e);}
                cache.evictAll();adapter.notifyDataSetChanged();
            }).show();
    }
    private void printPages(){
        PrintManager manager=(PrintManager)getSystemService(PRINT_SERVICE);
        if(manager==null) {toast("当前系统没有打印服务");return;}
        PrintAttributes attrs=new PrintAttributes.Builder().setMediaSize(a3 ? PrintAttributes.MediaSize.ISO_A3 :
            PrintAttributes.MediaSize.ISO_A4).setColorMode(PrintAttributes.COLOR_MODE_COLOR).build();
        busy=true;status("请在系统打印窗口选择打印机或保存为 PDF。",BLUE);
        try {
            Pages.PrintJob job=new Pages.PrintJob(this,pages.items,()->ui(()->{
                busy=false; status("已返回页面预览，扫描件保留在本机。",MUTED);
            }));
            if(manager.print("纸渡扫描件",job,attrs)==null) throw new IllegalStateException();
        } catch(RuntimeException e) {busy=false;status("打印服务不可用，请检查系统打印设置。",0xffa14921);}
    }
    private class Tiles extends BaseAdapter {
        @Override public int getCount(){return pages.items.size();}
        @Override public File getItem(int i){return pages.items.get(i);}
        @Override public long getItemId(int i){return i;}
        @Override public View getView(int index,View reuse,ViewGroup parent){
            LinearLayout tile=(LinearLayout)reuse;
            if(tile==null){
                tile=row(true);tile.setBackground(box(BG,9));
                tile.setPadding(dp(5),dp(6),dp(5),0);
                ImageView iv=new ImageView(MainActivity.this);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                add(tile,iv,-1,130,0,0);
                TextView caption=text("",12,INK,false); caption.setGravity(Gravity.CENTER);
                add(tile,caption,-1,28,0,0);
            }
            File file=getItem(index);
            ImageView iv=(ImageView)tile.getChildAt(0);
            TextView label=(TextView)tile.getChildAt(1);
            label.setText(pages.label(index));
            iv.setTag(file);
            Bitmap thumb=cache.get(file.getName());
            iv.setImageBitmap(thumb);
            if(thumb==null) thumbnails.execute(()->{
                try {
                    Bitmap loaded=Pages.decode(file,480);
                    ui(()->{
                        if(index>=pages.items.size() || pages.items.get(index)!=file) return;
                        cache.put(file.getName(),loaded);
                        if(iv.getTag()==file) iv.setImageBitmap(loaded);
                    });
                } catch(IOException e){ui(()->{if(iv.getTag()==file)label.setText("读取失败");});}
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
        TextView tip=text("双指缩放  ·  拖动查看  ·  双击还原",13,0xffb9cfea,false);tip.setGravity(Gravity.CENTER);
        add(frame,tip,-1,40,0,0);
        LinearLayout controls=row(false);
        class Viewer {
            int index;
            Button previous,next;
            Future<?> loading;
            void open(int i){
                if(i<0 || i>=pages.items.size()) return;
                index=i;
                label.setText(pages.label(i)+"    "+(i+1)+" / "+pages.items.size());
                enable(previous,i>0);enable(next,i+1<pages.items.size());
                if(loading!=null) loading.cancel(true);
                File page=pages.items.get(i);
                zoom.show(null);
                loading=details.submit(()->{
                    try {
                        Bitmap image=Pages.decode(page,3508);
                        ui(()->{ if(d.isShowing() && index==i) zoom.show(image); else image.recycle(); });
                    } catch(IOException | OutOfMemoryError e){ui(()->{if(index==i)label.setText("无法读取此页");});}
                });
            }
        }
        Viewer viewer=new Viewer();
        viewer.previous=button("上一页",false,()->viewer.open(viewer.index-1));
        viewer.next=button("下一页",false,()->viewer.open(viewer.index+1));
        add(controls,viewer.previous,0,46,0,1);
        add(controls,button("返回",true,d::dismiss),0,46,10,1);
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

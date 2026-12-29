package io.github.yuxioyr.scanferry;
import static io.github.yuxioyr.scanferry.Lang.tr;

import java.io.*;
import java.util.*;

/** Keeps the original sheet visible until capture and confirmation have both succeeded. */
final class Rescan implements Escl.Receiver, AutoCloseable {
    interface Prepare {File page(File source,String side,boolean flip) throws IOException;}
    final int sheet;
    final boolean duplex;
    final boolean insert;
    private final int face;
    private final Batch original;
    private final String[] sides;
    private final ArrayList<File> pending=new ArrayList<>();
    private final Prepare prepare;
    private final boolean flip;

    Rescan(Batch batch,int sheet,boolean flip,Prepare prepare){
        this(batch,sheet,false,false,flip,prepare);
    }

    Rescan(Batch batch,int sheet,boolean insert,boolean scanDuplex,boolean flip,Prepare prepare){
        this(batch,sheet,insert,scanDuplex,flip,prepare,-1);
    }

    Rescan(Batch batch,int sheet,boolean insert,boolean scanDuplex,boolean flip,Prepare prepare,int face){
        original=batch;
        this.face=face;
        this.sheet=sheet;
        this.insert=insert;
        duplex=insert ? scanDuplex : face<0 && batch.sheets.get(sheet).size()==2;
        sides=duplex ? new String[]{"A","B"} :
            new String[]{insert ? "" : Batch.side(batch.sheets.get(sheet).get(Math.max(0,face)))};
        this.flip=flip;
        this.prepare=prepare;
    }

    @Override public void receive(File source,int number) throws IOException {
        if(number!=pending.size()+1 || number>sides.length)
            throw new IOException(tr("补扫页数过多，请只放一张纸","Too many pages. Load just one sheet"));
        String side=sides[number-1];
        pending.add(prepare.page(source,side,number==2 && flip));
    }

    List<File> preview() throws IOException {
        if(pending.size()!=sides.length) throw new IOException(tr("未收到完整的补扫页面，请检查进纸器","Incomplete scan. Check the feeder"));
        return Collections.unmodifiableList(pending);
    }

    Batch confirm(Batch current) throws IOException {
        if(current!=original) throw new IOException(tr("页面已改变，请重新选择补扫位置","Pages changed. Select the target again"));
        List<File> pages=preview();
        if(face>=0){
            List<File> both=new ArrayList<>(current.sheets.get(sheet));
            both.set(face,pages.get(0));pages=both;
        }
        Batch next=insert ? current.insert(sheet,pages) : current.replace(sheet,pages);
        pending.clear();
        return next;
    }

    @Override public void close(){
        for(File f:pending) f.delete();
        pending.clear();
    }
}

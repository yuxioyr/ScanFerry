package io.github.yuxioyr.scanferry;
import static io.github.yuxioyr.scanferry.Lang.tr;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Immutable snapshot. Each line of the index is one physical sheet, in output order. */
final class Batch {
    private static final Pattern PAGE=Pattern.compile("(?:[0-9]{5}|[0-9a-f]{32})[AB]?\\.jpg");
    private final File dir;
    final List<List<File>> sheets;
    final List<File> items;
    private final int[] sheetIndex;
    private final int[] firstPage;

    private Batch(File dir,List<List<File>> rows) {
        this.dir=dir;
        sheets=Collections.unmodifiableList(rows);
        ArrayList<File> flat=new ArrayList<>();
        firstPage=new int[rows.size()];
        for(int i=0;i<rows.size();i++) {
            firstPage[i]=flat.size();
            flat.addAll(rows.get(i));
        }
        items=Collections.unmodifiableList(flat);
        sheetIndex=new int[items.size()];
        for(int i=0;i<rows.size();i++)
            Arrays.fill(sheetIndex,firstPage[i],firstPage[i]+rows.get(i).size(),i);
    }

    int sheet(int page){return sheetIndex[page];}
    int first(int sheet){return firstPage[sheet];}
    static String side(File page){
        String name=page.getName();
        return name.endsWith("A.jpg") ? "A" : name.endsWith("B.jpg") ? "B" : "";
    }

    static Batch load(File dir) throws IOException {
        if(!dir.isDirectory() && !dir.mkdirs()) throw new IOException(tr("无法打开页面目录","Cannot open page folder"));
        File index=new File(dir,"order.txt");
        File[] files=dir.listFiles();
        if(files==null) throw new IOException(tr("无法读取页面目录","Cannot read page folder"));
        List<List<File>> rows=new ArrayList<>();
        if(index.exists()) {
            try(BufferedReader in=Files.newBufferedReader(index.toPath(),StandardCharsets.UTF_8)) {
                String header=in.readLine();
                String line;
                while((line=in.readLine())!=null) {
                    ArrayList<File> row=new ArrayList<>();
                    for(String name:line.split(" ",-1)) {
                        if(!PAGE.matcher(name).matches()) throw new IOException(tr("页面索引无效","Invalid page index"));
                        row.add(new File(dir,name));
                    }
                    rows.add(Collections.unmodifiableList(row));
                }
                if(!("ScanFerry/1 "+rows.size()).equals(header))
                    throw new IOException(tr("页面索引不完整","Incomplete page index"));
            }
        } else {
            // 1.1 used sequential names. Only a contiguous front and back form a pair.
            Arrays.sort(files);
            for(File f:files) {
                if(!PAGE.matcher(f.getName()).matches()) continue;
                int last=rows.size()-1;
                if(last>=0 && side(f).equals("B") && rows.get(last).size()==1 &&
                    side(rows.get(last).get(0)).equals("A") &&
                    f.getName().length()==10 && rows.get(last).get(0).getName().length()==10 &&
                    Integer.parseInt(f.getName().substring(0,5))==
                        Integer.parseInt(rows.get(last).get(0).getName().substring(0,5))+1) {
                    rows.set(last,pair(rows.get(last).get(0),f));
                } else rows.add(Collections.singletonList(f));
            }
        }
        Batch result=new Batch(dir,rows);
        result.validate();
        if(!index.exists()) result.persist();
        // Old versions of replaced pages and interrupted scans are never re-imported.
        Set<File> live=new HashSet<>(result.items);
        for(File file:files)
            if(PAGE.matcher(file.getName()).matches() && !live.contains(file)) file.delete();
        return result;
    }

    private static List<File> pair(File front,File back) {
        return Collections.unmodifiableList(Arrays.asList(front,back));
    }

    private void validate() throws IOException {
        long bytes=0;
        Set<File> unique=new HashSet<>();
        for(List<File> row:sheets) {
            if(row.size()!=1 && !(row.size()==2 && side(row.get(0)).equals("A") && side(row.get(1)).equals("B")))
                throw new IOException(tr("正反面配对无效","Invalid duplex pairing"));
            for(File f:row) {
                if(!dir.equals(f.getParentFile()) || !PAGE.matcher(f.getName()).matches() ||
                    !unique.add(f) || !f.isFile() || f.length()==0)
                    throw new IOException(tr("页面文件缺失、重复或损坏","Page file missing, duplicated or damaged"));
                bytes+=f.length();
            }
        }
        if(items.size()>Escl.MAX_PAGES || bytes>Escl.MAX_BYTES)
            throw new IOException(tr("本批不能超过 500 页或 500 MB","Limit of 500 pages or 500 MB per batch"));
    }

    private void persist() throws IOException {
        File temp=new File(dir,"order.tmp");
        try {
            try(FileOutputStream stream=new FileOutputStream(temp);
                BufferedWriter out=new BufferedWriter(new OutputStreamWriter(stream,StandardCharsets.UTF_8))) {
                out.write("ScanFerry/1 "+sheets.size());
                out.newLine();
                for(List<File> row:sheets) {
                    out.write(row.get(0).getName());
                    if(row.size()==2) { out.write(' '); out.write(row.get(1).getName()); }
                    out.newLine();
                }
                out.flush();
                stream.getFD().sync();
            }
            Files.move(temp.toPath(),new File(dir,"order.txt").toPath(),
                StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally {temp.delete();}
    }

    private Batch commit(List<List<File>> rows) throws IOException {
        Batch next=new Batch(dir,rows);
        next.validate();
        Set<File> retained=new HashSet<>(next.items);
        next.persist();
        for(File file:items) if(!retained.contains(file)) file.delete();
        return next;
    }

    File stage(File temp,String suffix) throws IOException {
        File target=new File(dir,UUID.randomUUID().toString().replace("-","")+suffix+".jpg");
        if(!temp.renameTo(target)) throw new IOException(tr("保存失败，请检查可用空间","Save failed. Check free space"));
        return target;
    }

    Batch append(File file) throws IOException {
        ArrayList<List<File>> rows=new ArrayList<>(sheets);
        if(side(file).equals("B")) {
            int last=rows.size()-1;
            if(last<0 || rows.get(last).size()!=1 || !side(rows.get(last).get(0)).equals("A"))
                throw new IOException(tr("未找到本张正面","Missing front side"));
            rows.set(last,pair(rows.get(last).get(0),file));
        } else rows.add(Collections.singletonList(file));
        return commit(rows);
    }

    Batch move(int from,int to) throws IOException {
        if(from==to) return this;
        ArrayList<List<File>> rows=new ArrayList<>(sheets);
        rows.add(to,rows.remove(from));
        return commit(rows);
    }

    Batch replace(int sheet,List<File> replacements) throws IOException {
        if(replacements.size()!=sheets.get(sheet).size())
            throw new IOException(tr("补扫页数不符，请只放入一张纸","Page count mismatch. Load one sheet only"));
        for(int i=0;i<replacements.size();i++)
            if(!side(replacements.get(i)).equals(side(sheets.get(sheet).get(i))))
                throw new IOException(tr("补扫页面顺序不符","Incorrect side order"));
        ArrayList<List<File>> rows=new ArrayList<>(sheets);
        rows.set(sheet,Collections.unmodifiableList(new ArrayList<>(replacements)));
        return commit(rows);
    }

    Batch insert(int position,List<File> pages) throws IOException {
        ArrayList<List<File>> rows=new ArrayList<>(sheets);
        rows.add(position,Collections.unmodifiableList(new ArrayList<>(pages)));
        return commit(rows);
    }

    Batch remove(int page,boolean whole) throws IOException {
        ArrayList<List<File>> rows=new ArrayList<>(sheets);
        int s=sheet(page);
        if(whole || rows.get(s).size()==1) rows.remove(s);
        else rows.set(s,Collections.singletonList(rows.get(s).get(page==first(s) ? 1 : 0)));
        return commit(rows);
    }

    Batch clear() throws IOException {return commit(Collections.emptyList());}
}

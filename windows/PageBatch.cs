using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.Json;

// A missing side stays missing even if neighbouring pages are deleted or reordered.
internal sealed record ScanSheet(int Number, bool Duplex, string? Front, string? Back)
{
    [System.Text.Json.Serialization.JsonIgnore]
    public IEnumerable<string> Paths {
        get { if (Front != null) yield return Front; if (Back != null) yield return Back; }
    }
    [System.Text.Json.Serialization.JsonIgnore]
    public IEnumerable<string> Names {
        get {
            if (Front != null) yield return Duplex ? $"scan{Number:D4}A" : $"scan{Number:D4}";
            if (Back != null) yield return $"scan{Number:D4}B";
        }
    }
}

internal sealed class PageBatch
{
    readonly List<ScanSheet> rows = [];
    internal IReadOnlyList<ScanSheet> Rows => rows;
    internal int Count => rows.Count;
    internal int Pages => rows.Sum(s => (s.Front == null ? 0 : 1) + (s.Back == null ? 0 : 1));
    internal string[] Paths => rows.SelectMany(s=>s.Paths).ToArray();
    internal string[] Names => rows.SelectMany(s=>s.Names).ToArray();
    internal int Find(int number) => rows.FindIndex(s=>s.Number==number);
    internal int First(int index) => rows.Take(index).Sum(s=>s.Paths.Count());
    internal int NumberAt(int page) => rows.SelectMany(s=>s.Paths.Select(_=>s.Number)).ElementAt(page);

    internal void Add(int page,string path,bool duplex)
    {
        int n = duplex ? (page+1)/2 : page;
        bool back = duplex && page%2==0;
        if (back && Count>0 && rows[^1].Number==n && rows[^1].Back==null)
            rows[^1]=rows[^1] with { Back=path };
        else rows.Add(new(n,duplex,back?null:path,back?path:null));
    }

    PageBatch Edited(Action<List<ScanSheet>> edit)
    {
        var result=new PageBatch();
        result.rows.AddRange(rows);
        edit(result.rows);
        for(int i=0;i<result.Count;i++) result.rows[i]=result.rows[i] with { Number=i+1 };
        return result;
    }

    internal PageBatch Insert(int at,PageBatch other) => Edited(r=>r.InsertRange(at,other.rows));
    internal PageBatch Move(int from,int to) => Edited(r=>{var s=r[from];r.RemoveAt(from);r.Insert(to,s);});
    internal PageBatch Delete(int index,bool back,bool both) => Edited(r=>{
        var sheet=r[index];
        if (both || sheet.Front==null || sheet.Back==null) r.RemoveAt(index);
        else r[index]=back ? sheet with {Back=null} : sheet with {Front=null};
    });

    internal PageBatch Replace(int index,bool back,bool both,string[] files)
    {
        var sheet=rows[index];
        if(files.Length!=(both?2:1) || both && !sheet.Duplex || !both && (back?sheet.Back:sheet.Front)==null)
            throw new IOException(Ui.T("补扫页数不符，原页已保留。","Wrong page count. Originals kept."));
        return Edited(r=>r[index]=both ? sheet with {Front=files[0],Back=files[1]} :
            back ? sheet with {Back=files[0]} : sheet with {Front=files[0]});
    }

    internal void Validate()
    {
        if(Pages>500 || Paths.Sum(p=>new FileInfo(p).Length)>500L*1024*1024)
            throw new IOException(Ui.T("每批最多 500 页或 500 MB。","Up to 500 pages or 500 MB per batch."));
    }

    internal void Store(string file)
    {
        Validate();
        Directory.CreateDirectory(Path.GetDirectoryName(file)!);
        string tmp=file+"."+Guid.NewGuid().ToString("N");
        try {
            File.WriteAllText(tmp,JsonSerializer.Serialize(rows));
            File.Move(tmp,file,true);
        } finally {if(File.Exists(tmp)) File.Delete(tmp);}
    }

    internal static PageBatch Load(string file)
    {
        var batch=new PageBatch();
        if(!File.Exists(file))return batch;
        if(new FileInfo(file).Length>2_000_000)throw new InvalidDataException();
        var data=JsonSerializer.Deserialize<ScanSheet[]>(File.ReadAllText(file)) ?? throw new InvalidDataException();
        foreach(var s in data) {
            if(s==null || s.Number<1 || s.Number>5000 || batch.Find(s.Number)>=0 || !s.Paths.Any() ||
                !s.Duplex && s.Back!=null || s.Paths.Any(p=>!Path.IsPathFullyQualified(p) || p.StartsWith(@"\\") ||
                    !File.Exists(p) || Path.GetExtension(p).ToLowerInvariant() is not (".jpg" or ".png" or ".tif")))
                throw new InvalidDataException();
            batch.rows.Add(s);
        }
        batch.Validate();
        return batch;
    }
}

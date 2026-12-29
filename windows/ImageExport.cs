using System;
using System.Drawing;
using System.IO;
using System.Windows.Forms;
using NAPS2.Images;
using NAPS2.Images.Gdi;

internal sealed class ImageExport : Form
{
    readonly ComboBox format = new() { DropDownStyle = ComboBoxStyle.DropDownList, Dock = DockStyle.Fill };
    readonly ComboBox scope = new() { DropDownStyle = ComboBoxStyle.DropDownList, Dock = DockStyle.Fill };
    readonly TextBox destination = new() { ReadOnly = true, Dock = DockStyle.Fill, BackColor = Color.White };
    public string Extension => new[] {"jpg","png","tif"}[format.SelectedIndex];
    public bool CurrentOnly => scope.SelectedIndex == 1;
    public string Destination => destination.Text;

    internal ImageExport(int total, int current, string directory)
    {
        Text = Ui.T("导出图片","Images");
        StartPosition = FormStartPosition.CenterParent;
        Font = new Font("Microsoft YaHei UI", 10);
        ClientSize = new Size(528, 270);
        BackColor = Color.White;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        var layout = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(18), ColumnCount = 3, RowCount = 5 };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,96));
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,95));
        foreach (int row in new[]{44,44,46,49,47}) layout.RowStyles.Add(new RowStyle(SizeType.Absolute,row));
        Controls.Add(layout);
        void Add(string text, Control field, int row) {
            layout.Controls.Add(new Label { Text = text, Dock=DockStyle.Fill, TextAlign = ContentAlignment.MiddleLeft },0,row);
            field.AccessibleName = text;
            field.Margin = new Padding(3,9,3,0);
            layout.Controls.Add(field,1,row);
            if (row < 2) layout.SetColumnSpan(field,2);
        }
        format.Items.AddRange([Ui.T("JPG（JPEG）","JPEG"),"PNG",Ui.T("TIFF（每页单独保存）","TIFF (one file per page)")]);
        scope.Items.AddRange([Ui.T($"全部扫描件（{total} 页）",$"All pages ({total})"), Ui.T($"当前这张纸（{current} 页）",$"This sheet ({current} pages)")]);
        format.SelectedIndex = scope.SelectedIndex = 0;
        destination.Text = directory;
        Add(Ui.T("图片格式","Format"),format,0);
        Add(Ui.T("导出范围","Range"),scope,1);
        Add(Ui.T("保存位置","Destination"),destination,2);
        var browse = new Button { Text=Ui.T("浏览…","Browse…"), Dock=DockStyle.Fill, Margin=new Padding(3,5,3,5) };
        browse.Click += (_,_) => {
            using var pick = new FolderBrowserDialog { Description = Ui.T("选择图片导出目录","Select export folder"), SelectedPath = destination.Text };
            if (pick.ShowDialog(this) == DialogResult.OK) destination.Text = pick.SelectedPath;
        };
        layout.Controls.Add(browse,2,2);
        var note = new Label { Text=Ui.T("新建文件夹，按预览顺序和正反面编号导出。","A new folder will contain files in preview order, with side labels."), ForeColor=Color.SlateGray, Dock=DockStyle.Fill, TextAlign=ContentAlignment.MiddleLeft };
        layout.Controls.Add(note,0,3);
        layout.SetColumnSpan(note,3);
        var ok = new Button { Text=Ui.T("导出","Export"), DialogResult=DialogResult.OK, Dock=DockStyle.Fill, BackColor=Color.FromArgb(0,107,101), ForeColor=Color.White, FlatStyle=FlatStyle.Flat };
        var cancel = new Button { Text=Ui.T("取消","Cancel"), DialogResult=DialogResult.Cancel, Anchor=AnchorStyles.Right, Size=new Size(90,38) };
        layout.Controls.Add(cancel,1,4);
        layout.Controls.Add(ok,2,4);
        AcceptButton = ok;
        CancelButton = cancel;
    }

    internal static string Write(string[] paths, string parent, string extension, int quality, string[]? names=null)
    {
        if (paths.Length == 0) throw new IOException(Ui.T("没有可以导出的图片。","No images to export."));
        var type = extension switch {
            "jpg" => ImageFileFormat.Jpeg, "png" => ImageFileFormat.Png, "tif" => ImageFileFormat.Tiff,
            _ => throw new IOException(Ui.T("不支持此图片格式。","Unsupported image format."))
        };
        var folder = Scanner.NewFolder(parent);
        var context = new GdiImageContext();
        for(int i=0;i<paths.Length;i++) {
            var path=paths[i];
            var output = Path.Combine(folder, (names?[i] ?? Path.GetFileNameWithoutExtension(path)) + "." + extension);
            if (string.Equals(Path.GetExtension(path), "." + extension, StringComparison.OrdinalIgnoreCase)) {
                File.Copy(path,output,false);
                continue;
            }
            using var page = context.Load(path);
            using var stream = new FileStream(output,FileMode.CreateNew,FileAccess.Write);
            page.Save(stream,type,new ImageSaveOptions {Quality=quality});
        }
        return folder;
    }
}

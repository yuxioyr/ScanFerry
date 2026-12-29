using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Linq;
using System.Threading.Tasks;
using System.Windows.Forms;

internal sealed partial class Desktop
{
    internal sealed class PageGallery : ScrollableControl
    {
        sealed record Page(int Number, string Path, bool Duplex)
        {
            public int Sheet => Duplex ? (Number + 1) / 2 : Number;
            public string Label => !Duplex ? Ui.T($"第 {Number} 页",$"Page {Number}") :
                Ui.T($"第 {Sheet} 张 · {(Number % 2 == 1 ? "正面" : "背面")}",$"Sheet {Sheet} · {(Number % 2 == 1 ? "Front" : "Back")}");
        }

        readonly List<Page> pages = [];
        readonly Dictionary<int, Bitmap?> cache = [];
        PageViewer? viewer;
        int selected, columns = 1, cellWidth = 1, cellHeight = 1;
        bool loading;
        public event Action? SelectionChanged;
        public event Action<int,int>? SheetMoved;
        [System.ComponentModel.DesignerSerializationVisibility(System.ComponentModel.DesignerSerializationVisibility.Hidden)]
        internal bool Editing {get;set;}
        public int CurrentIndex => selected;
        public bool IsBack => pages.Count>0 && pages[selected].Duplex && pages[selected].Number%2==0;
        int dragging = -1;
        Point origin;
        public int CurrentSheet => pages.Count == 0 ? 0 : pages[selected].Sheet;
        public string CurrentLabel => pages.Count == 0 ? "" : pages[selected].Label;
        internal int CachedCount => cache.Count;
        internal bool VisiblePagesReady {
            get {
                var (first, end) = VisibleRange();
                return end > first && Enumerable.Range(first, end - first).All(i => cache.ContainsKey(i));
            }
        }

        public PageGallery()
        {
            AutoScroll = DoubleBuffered = ResizeRedraw = true;
            Dock = DockStyle.Fill;
            BackColor = Surface;
            AccessibleName = Ui.T("扫描页缩略图","Thumbnails");
            SetStyle(ControlStyles.Selectable, true);
            TabStop = true;
        }

        public void ClearPages()
        {
            viewer?.Close();
            pages.Clear();
            selected = 0;
            foreach (var image in cache.Values) image?.Dispose();
            cache.Clear();
            AutoScrollPosition = Point.Empty;
            Arrange();
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing) {
                viewer?.Dispose();
                foreach (var image in cache.Values) image?.Dispose();
                cache.Clear();
            }
            base.Dispose(disposing);
        }

        public void Append(int number, string path, bool duplex)
        {
            pages.Add(new Page(number, path, duplex));
            Arrange();
            viewer?.UpdateCount();
        }

        protected override void OnResize(EventArgs e)
        {
            base.OnResize(e);
            Arrange();
        }

        void Arrange()
        {
            int width = Math.Max(1, ClientSize.Width);
            columns = Math.Max(1, width / LogicalToDeviceUnits(128));
            cellWidth = width / columns;
            cellHeight = LogicalToDeviceUnits(178);
            AutoScrollMinSize = new Size(0, (pages.Count + columns - 1) / columns * cellHeight);
            Invalidate();
        }

        Rectangle Cell(int index) => new(index % columns * cellWidth,
            index / columns * cellHeight + AutoScrollPosition.Y, cellWidth, cellHeight);

        (int first, int end) VisibleRange()
        {
            int offset = -AutoScrollPosition.Y;
            return (offset / cellHeight * columns,
                Math.Min(pages.Count, (offset + ClientSize.Height + cellHeight - 1) / cellHeight * columns));
        }

        static Bitmap? Thumbnail(string path)
        {
            try {
                using var source = Image.FromFile(path);
                double ratio = Math.Min(1, 288d / Math.Max(source.Width, source.Height));
                return new Bitmap(source, Math.Max(1, (int)(source.Width * ratio)), Math.Max(1, (int)(source.Height * ratio)));
            } catch (Exception) { return null; }
        }

        // Decode one visible page at a time. Scrolling or starting a new batch
        // changes the work list without queuing hundreds of full-size images.
        async void LoadVisible()
        {
            if (loading) return;
            loading = true;
            try {
                while (!IsDisposed && IsHandleCreated) {
                    var (first, end) = VisibleRange();
                    int index = first;
                    while (index < end && cache.ContainsKey(index)) index++;
                    if (index >= end) break;
                    var page = pages[index];
                    var image = await Task.Run(() => Thumbnail(page.Path));
                    if (IsDisposed || index >= pages.Count || !ReferenceEquals(page, pages[index])) {
                        image?.Dispose();
                        continue;
                    }
                    cache[index] = image;
                    if (cache.Count > Math.Max(48, 2 * (end - first))) {
                        foreach (int old in cache.Keys.Where(i => i < first || i >= end).ToArray()) {
                            cache[old]?.Dispose();
                            cache.Remove(old);
                        }
                    }
                    Invalidate(Cell(index));
                }
            } finally { loading = false; }
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            base.OnPaint(e);
            var (first, end) = VisibleRange();
            var g = e.Graphics;
            g.InterpolationMode = InterpolationMode.HighQualityBilinear;
            int gap = LogicalToDeviceUnits(6), caption = LogicalToDeviceUnits(27);
            using var outline = new Pen(Color.FromArgb(196, 219, 215));
            using var active = new Pen(Accent, LogicalToDeviceUnits(2));
            for (int i = first; i < end; i++) {
                var card = Cell(i);
                if (!card.IntersectsWith(e.ClipRectangle)) continue;
                card.Inflate(-gap, -gap);
                g.FillRectangle(Brushes.White, card);
                var area = new Rectangle(card.X + gap, card.Y + gap, card.Width - 2 * gap, card.Height - gap - caption);
                bool ready = cache.TryGetValue(i, out var image);
                if (image != null) {
                    float scale = Math.Min((float)area.Width / image.Width, (float)area.Height / image.Height);
                    float w = image.Width * scale, h = image.Height * scale;
                    g.DrawImage(image, area.X + (area.Width - w) / 2, area.Y + (area.Height - h) / 2, w, h);
                } else DrawCentered(g, ready ? Ui.T("无法读取","Read error") : Ui.T("加载中…","Loading…"), Font, area, Muted);
                var label = new Rectangle(card.X, card.Bottom - caption, card.Width, caption);
                DrawCentered(g, pages[i].Label, Font, label, i == selected ? Accent : Ink);
                g.DrawRectangle(i == selected ? active : outline, card);
            }
            LoadVisible();
        }

        int Hit(Point p)
        {
            int col = p.X / cellWidth, row = (p.Y - AutoScrollPosition.Y) / cellHeight;
            int index = row * columns + col;
            return col < columns && index >= 0 && index < pages.Count ? index : -1;
        }

        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
            if (Editing && dragging>=0 && e.Button==MouseButtons.Left) {
                if (Math.Abs(e.Y-origin.Y)+Math.Abs(e.X-origin.X)>LogicalToDeviceUnits(5)) {
                    Cursor=Cursors.SizeAll;
                    if(e.Y<20 || e.Y>Height-20)
                        AutoScrollPosition=new Point(0,Math.Max(0,-AutoScrollPosition.Y+(e.Y<20?-18:18)));
                }
                return;
            }
            Cursor = Hit(e.Location) >= 0 ? Cursors.Hand : Cursors.Default;
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            if(!Editing || e.Button!=MouseButtons.Left) return;
            dragging=Hit(e.Location);
            origin=e.Location;
            if(dragging>=0) SelectPage(dragging);
        }

        protected override void OnMouseUp(MouseEventArgs e)
        {
            base.OnMouseUp(e);
            int from=dragging;
            dragging=-1;
            int target=Hit(e.Location);
            if(Editing && from>=0 && from<pages.Count && target>=0 && ClientRectangle.Contains(e.Location)
                && pages[from].Sheet!=pages[target].Sheet && e.Button==MouseButtons.Left)
                SheetMoved?.Invoke(pages[from].Sheet,pages[target].Sheet);
        }

        protected override void OnMouseClick(MouseEventArgs e)
        {
            base.OnMouseClick(e);
            int index = Hit(e.Location);
            if (!Editing && e.Button == MouseButtons.Left && index >= 0) OpenPage(index);
        }

        protected override bool ProcessCmdKey(ref Message msg, Keys keyData)
        {
            if (pages.Count != 0) {
                if (keyData == Keys.Enter || keyData == Keys.Space) { OpenPage(selected); return true; }
                int delta = keyData switch {
                    Keys.Left => -1, Keys.Right => 1, Keys.Up => -columns, Keys.Down => columns, _ => 0
                };
                if (delta != 0) { SelectPage(selected + delta); return true; }
            }
            return base.ProcessCmdKey(ref msg, keyData);
        }

        internal void SelectPage(int index)
        {
            if (index < 0 || index >= pages.Count) return;
            selected = index;
            var card = Cell(index);
            int offset = -AutoScrollPosition.Y;
            if (card.Top < 0) AutoScrollPosition = new Point(0, offset + card.Top);
            else if (card.Bottom > ClientSize.Height)
                AutoScrollPosition = new Point(0, offset + card.Bottom - ClientSize.Height);
            Invalidate();
            SelectionChanged?.Invoke();
            viewer?.ShowPage();
        }

        protected override void OnMouseDoubleClick(MouseEventArgs e)
        {
            base.OnMouseDoubleClick(e);
            if(Editing && e.Button==MouseButtons.Left && Hit(e.Location) is int i && i>=0) OpenPage(i);
        }

        internal void OpenPage(int index)
        {
            SelectPage(index);
            if (viewer != null) {
                if (viewer.WindowState == FormWindowState.Minimized) viewer.WindowState = FormWindowState.Normal;
                viewer.Activate();
                return;
            }
            viewer = new PageViewer(this);
            viewer.FormClosed += (_, _) => { viewer = null; Focus(); };
            viewer.Show(FindForm());
            viewer.ShowPage();
        }

        sealed class PageViewer : Form
        {
            readonly PageGallery gallery;
            readonly PageCanvas canvas = new();
            readonly Button previous = ActionButton(Ui.T("上一页","Previous")), nextPage = ActionButton(Ui.T("下一页","Next"));
            readonly Label position = Caption(""), percent = Caption("");
            public PageViewer(PageGallery gallery)
            {
                this.gallery = gallery;
                AutoScaleMode = AutoScaleMode.Dpi;
                AutoScaleDimensions = new SizeF(96, 96);
                Font = gallery.Font;
                Icon = gallery.FindForm()?.Icon;
                StartPosition = FormStartPosition.Manual;
                MinimumSize = new Size(760, 420);
                var work = Screen.FromControl(gallery).WorkingArea;
                Size = new Size(Math.Min(work.Width, LogicalToDeviceUnits(1100)), Math.Min(work.Height, LogicalToDeviceUnits(880)));
                Location = new Point(work.X + (work.Width - Width) / 2, work.Y + (work.Height - Height) / 2);
                var layout = Grid([-1], [54, -1, 32], Color.White);
                Controls.Add(layout);
                var toolbar = Grid([82,82,-1,48,72,48,94,78,80], [-1], Color.White);
                toolbar.Padding = new Padding(8,5,8,5);
                layout.Controls.Add(toolbar,0,0);
                layout.Controls.Add(canvas,0,1);
                var tip = Caption(Ui.T("滚轮缩放   ·   按住左键拖动   ·   ← → 翻页   ·   Esc 返回","Wheel to zoom · Drag to pan · ← → to navigate · Esc to return"), 9);
                tip.TextAlign = position.TextAlign = percent.TextAlign = ContentAlignment.MiddleCenter;
                layout.Controls.Add(tip,0,2);
                var minus = ActionButton("−");
                var plus = ActionButton("＋");
                minus.AccessibleName = Ui.T("缩小","Zoom out");
                plus.AccessibleName = Ui.T("放大","Zoom in");
                var fit = ActionButton(Ui.T("适应窗口","Fit"));
                var actual = ActionButton(Ui.T("原尺寸","Actual size"));
                var close = ActionButton(Ui.T("返回","Back"), true);
                toolbar.Controls.AddRange([previous,nextPage,position,minus,percent,plus,fit,actual,close]);
                previous.Click += (_,_) => gallery.SelectPage(gallery.selected - 1);
                nextPage.Click += (_,_) => gallery.SelectPage(gallery.selected + 1);
                minus.Click += (_,_) => canvas.ZoomBy(0.8f);
                plus.Click += (_,_) => canvas.ZoomBy(1.25f);
                fit.Click += (_,_) => canvas.Fit();
                actual.Click += (_,_) => canvas.ActualSize();
                close.Click += (_,_) => Close();
                canvas.ZoomChanged += scale => percent.Text = scale > 0 ? $"{scale * 100:0}%" : "—";
            }

            public void UpdateCount()
            {
                int index = gallery.selected;
                previous.Enabled = index > 0;
                nextPage.Enabled = index < gallery.pages.Count - 1;
                position.Text = $"{gallery.CurrentLabel}    {index + 1} / {gallery.pages.Count}";
                Text = Ui.T($"扫描预览 · {position.Text}",$"Preview · {position.Text}");
            }

            public void ShowPage()
            {
                UpdateCount();
                canvas.LoadPage(gallery.pages[gallery.selected].Path);
            }

            protected override bool ProcessCmdKey(ref Message msg, Keys keyData)
            {
                switch (keyData) {
                    case Keys.Escape: Close(); return true;
                    case Keys.Left: case Keys.PageUp: previous.PerformClick(); return true;
                    case Keys.Right: case Keys.PageDown: nextPage.PerformClick(); return true;
                    case Keys.Add: case Keys.Oemplus: canvas.ZoomBy(1.25f); return true;
                    case Keys.Subtract: case Keys.OemMinus: canvas.ZoomBy(0.8f); return true;
                    default: return base.ProcessCmdKey(ref msg, keyData);
                }
            }
        }
    }

    static void DrawCentered(Graphics g, string text, Font font, Rectangle bounds, Color color) =>
        TextRenderer.DrawText(g, text, font, bounds, color, TextFormatFlags.HorizontalCenter |
            TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine | TextFormatFlags.EndEllipsis);

    internal sealed class PageCanvas : Control
    {
        Image? image;
        PointF origin;
        Point? drag;
        float scale;
        bool fitting = true, loading;
        string? requested;
        public event Action<float>? ZoomChanged;
        internal float ScaleFactor => scale;
        Point Center => new(ClientSize.Width / 2, ClientSize.Height / 2);
        float FitScale => image == null ? 0 : Math.Min(
            Math.Max(1, ClientSize.Width - 24f) / image.Width,
            Math.Max(1, ClientSize.Height - 24f) / image.Height);

        public PageCanvas()
        {
            Dock = DockStyle.Fill;
            Margin = Padding.Empty;
            DoubleBuffered = ResizeRedraw = true;
            BackColor = Surface;
        }

        public async void LoadPage(string path)
        {
            requested = path;
            if (loading) return;
            image?.Dispose();
            image = null;
            loading = true;
            scale = 0;
            ZoomChanged?.Invoke(0);
            Invalidate();
            while (!IsDisposed) {
                string current = requested;
                var result = await Task.Run(() => {
                    try {
                        using var original = Image.FromFile(current);
                        return new Bitmap(original);
                    } catch (Exception) { return null; }
                });
                if (IsDisposed || current != requested) { result?.Dispose(); continue; }
                image = result;
                loading = false;
                Fit();
                break;
            }
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing) image?.Dispose();
            base.Dispose(disposing);
        }

        public void Fit()
        {
            fitting = true;
            scale = FitScale;
            ClampPosition();
        }

        public void ActualSize() => SetZoom(1, Center);
        public void ZoomBy(float factor) => SetZoom(scale * factor, Center);

        void SetZoom(float value, Point anchor)
        {
            if (image == null || scale <= 0) return;
            fitting = false;
            float target = Math.Clamp(value, Math.Min(0.05f, FitScale), Math.Max(FitScale, 8f));
            origin.X = anchor.X - (anchor.X - origin.X) * target / scale;
            origin.Y = anchor.Y - (anchor.Y - origin.Y) * target / scale;
            scale = target;
            ClampPosition();
        }

        void ClampPosition()
        {
            static float Clamp(float start, float size, int viewport) => size <= viewport
                ? (viewport - size) / 2 : Math.Clamp(start, viewport - size, 0);
            if (image != null) {
                origin.X = Clamp(origin.X, image.Width * scale, ClientSize.Width);
                origin.Y = Clamp(origin.Y, image.Height * scale, ClientSize.Height);
                Cursor = scale > FitScale ? Cursors.SizeAll : Cursors.Hand;
            }
            ZoomChanged?.Invoke(scale);
            Invalidate();
        }

        protected override void OnResize(EventArgs e)
        {
            base.OnResize(e);
            if (fitting) Fit(); else ClampPosition();
        }

        protected override void OnMouseWheel(MouseEventArgs e)
        {
            base.OnMouseWheel(e);
            SetZoom(scale * MathF.Pow(1.25f, e.Delta / 120f), e.Location);
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            if (e.Button != MouseButtons.Left) return;
            Focus();
            Capture = true;
            drag = e.Location;
        }

        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
            if (drag is not Point last) return;
            origin.X += e.X - last.X;
            origin.Y += e.Y - last.Y;
            drag = e.Location;
            ClampPosition();
        }

        protected override void OnMouseCaptureChanged(EventArgs e)
        {
            base.OnMouseCaptureChanged(e);
            if (!Capture) drag = null;
        }

        protected override void OnMouseDoubleClick(MouseEventArgs e)
        {
            base.OnMouseDoubleClick(e);
            if (fitting) SetZoom(Math.Max(1, scale * 2), e.Location);
            else Fit();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            base.OnPaint(e);
            if (image == null) {
                DrawCentered(e.Graphics, loading ? Ui.T("正在加载原图…","Loading…") : Ui.T("无法读取图片，请检查扫描文件夹。","Could not read page. Check the scan folder."), Font, ClientRectangle, Muted);
                return;
            }
            e.Graphics.InterpolationMode = scale < 1 ? InterpolationMode.HighQualityBilinear : InterpolationMode.NearestNeighbor;
            e.Graphics.PixelOffsetMode = PixelOffsetMode.Half;
            e.Graphics.DrawImage(image, origin.X, origin.Y, image.Width * scale, image.Height * scale);
        }
    }
}

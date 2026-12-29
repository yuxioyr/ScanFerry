using System;
using System.IO;
using System.Text.Json;

// Desktop settings are local to this Windows user.
internal sealed class ScannerPreferences(string root)
{
    internal string BatchFile => Path.Combine(root,"desktop-pages.json");
    internal string Printer { get => Read(Path.Combine(root,"printer.txt")) ?? ""; set => Write(Path.Combine(root,"printer.txt"),value); }
    internal string Language { get => Read(Path.Combine(root,"language.txt")) ?? "system"; set => Write(Path.Combine(root,"language.txt"),value); }
    internal sealed record DefaultDevice(string Id, string Name, string Driver);
    readonly string pinnedFile = Path.Combine(root, "desktop-default.json");
    readonly string lastFile = Path.Combine(root, "desktop-device.txt");
    string ProfilePath(string id) => Path.Combine(root, "profiles", id + ".json");

    static void Write(string path, string value)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        var tmp = path + "." + Guid.NewGuid().ToString("N");
        try {
            File.WriteAllText(tmp, value);
            File.Move(tmp, path, true);
        } finally { if (File.Exists(tmp)) File.Delete(tmp); }
    }

    static string? Read(string path)
    {
        try { return File.Exists(path) ? File.ReadAllText(path).Trim() : null; }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { return null; }
    }

    internal DefaultDevice? Pinned {
        get {
            try {
                var item = JsonSerializer.Deserialize<DefaultDevice>(Read(pinnedFile) ?? "null");
                return item is { Id.Length: > 0, Name.Length: > 0, Driver.Length: > 0 } ? item : null;
            } catch (JsonException) { return null; }
        }
    }
    internal string? PreferredId => Pinned?.Id ?? Read(lastFile);

    internal void SetDefault(DeviceChoice? device)
    {
        var item = device == null ? null : new DefaultDevice(device.Id, device.Name, device.Driver);
        Write(pinnedFile, JsonSerializer.Serialize(item));
    }

    internal ScanProfile Load(string id)
    {
        try {
            var profile = JsonSerializer.Deserialize<ScanProfile>(Read(ProfilePath(id)) ?? "null");
            profile?.Validate();
            return profile ?? new();
        }
        catch (Exception e) when (e is IOException or JsonException) { return new(); }
    }

    // Called only after the driver has finished normally. A partial duplex batch
    // without blank filtering must not replace a known working configuration.
    internal bool Remember(string id, ScanProfile plan, int pages)
    {
        if (pages <= 0 || (plan.Duplex && !plan.SkipBlank && pages % 2 != 0)) return false;
        plan.Validate();
        Write(ProfilePath(id), JsonSerializer.Serialize(plan));
        Write(lastFile, id);
        return true;
    }
}

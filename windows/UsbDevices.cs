using System;
using System.Collections.Generic;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;

// Enumerate present USB imaging devices without opening any vendor driver.
internal static class UsbDevices
{
    [StructLayout(LayoutKind.Sequential)]
    struct DeviceInfo
    {
        public int Size;
        public Guid ClassGuid;
        public uint DevInst;
        public IntPtr Reserved;
    }

    [DllImport("setupapi.dll", CharSet = CharSet.Unicode)]
    static extern IntPtr SetupDiGetClassDevs(ref Guid type, string enumerator, IntPtr owner, uint flags);
    [DllImport("setupapi.dll")]
    static extern bool SetupDiEnumDeviceInfo(IntPtr set, uint index, ref DeviceInfo info);
    [DllImport("setupapi.dll", CharSet = CharSet.Unicode)]
    static extern bool SetupDiGetDeviceRegistryProperty(IntPtr set, ref DeviceInfo info, uint key,
        out uint type, byte[] data, int length, out int needed);
    [DllImport("setupapi.dll")]
    static extern bool SetupDiDestroyDeviceInfoList(IntPtr set);
    [DllImport("cfgmgr32.dll")]
    static extern uint CM_Get_DevNode_Status(out uint status, out uint problem, uint devInst, uint flags);

    static string Normalize(string value) =>
        string.Concat(value.Where(char.IsLetterOrDigit)).ToUpperInvariant();

    internal static bool Matches(string driverName, IEnumerable<string> names)
    {
        string target = Normalize(driverName);
        return target.Length > 0 && names.Any(name => Normalize(name) == target);
    }

    public static List<string> Present()
    {
        var names = new List<string>();
        var imageClass = new Guid("6bdd1fc6-810f-11d0-bec7-08002be2092f");
        const uint present = 2, started = 8, problem = 0x400;
        var set = SetupDiGetClassDevs(ref imageClass, "USB", IntPtr.Zero, present);
        if (set == new IntPtr(-1)) return names;
        try {
            var info = new DeviceInfo { Size = Marshal.SizeOf<DeviceInfo>() };
            for (uint i = 0; SetupDiEnumDeviceInfo(set, i, ref info); i++) {
                if (CM_Get_DevNode_Status(out uint state,out _,info.DevInst,0) != 0 ||
                    (state & (started | problem)) != started) continue;
                foreach (uint property in new uint[] { 12, 0 }) { // FriendlyName and DeviceDesc
                    var bytes = new byte[2048];
                    if (SetupDiGetDeviceRegistryProperty(set,ref info,property,out uint type,bytes,bytes.Length,out int n) && type == 1)
                        names.Add(Encoding.Unicode.GetString(bytes,0,n).TrimEnd('\0'));
                }
            }
        } finally { SetupDiDestroyDeviceInfoList(set); }
        return names;
    }
}

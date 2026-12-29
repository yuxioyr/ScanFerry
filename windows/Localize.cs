using System.Globalization;
internal static class Ui
{
    internal static bool English {get;private set;}
    internal static void Use(string preference) => English = preference=="en" ||
        preference=="system" && CultureInfo.CurrentUICulture.TwoLetterISOLanguageName!="zh";
    internal static string T(string chinese,string english) => English?english:chinese;
    internal static void FormatPaper(System.Windows.Forms.ComboBox box)
    {
        box.FormattingEnabled=true;
        box.Format+=(_,e)=>{if(e.ListItem is "自定义") e.Value=T("自定义","Custom");};
    }
}

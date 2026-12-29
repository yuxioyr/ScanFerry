package io.github.yuxioyr.scanferry;

/** Optional, read-only integration check against a selected local printer. */
public final class PrinterCheck {
    public static void main(String[] args) throws Exception {
        if(args.length!=1) throw new IllegalArgumentException("Supply one LAN IP[:port][/path]");
        PrinterStatus printer=new PrinterStatus(args[0]);
        printer.query();
        System.out.println("Model="+printer.get("printer-make-and-model",0)+
            " state="+printer.get("printer-state",0)+" queue="+printer.get("queued-job-count",0));
        System.out.println("Reasons="+printer.all("printer-state-reasons"));
        for(PrinterStatus.Supply s:printer.supplies())
            System.out.println(s.name+" "+s.color+" "+(s.percent<0?"unknown":s.percent+"%"));
    }
}

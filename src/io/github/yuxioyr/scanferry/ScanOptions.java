package io.github.yuxioyr.scanferry;

/** One immutable job, including the processing applied before a page enters the batch. */
final class ScanOptions {
    enum Tone { COLOR, GRAY, BW }
    final boolean a3,platen,duplex,deskew,crop;
    final int dpi;
    final Tone tone;

    ScanOptions(boolean a3,boolean platen,boolean duplex,int dpi,Tone tone,boolean deskew,boolean crop){
        this.a3=a3;
        this.platen=platen;
        this.duplex=!platen && duplex;
        this.dpi=dpi;
        this.tone=tone;
        this.deskew=deskew;
        this.crop=crop;
    }

    String[] modes(){
        switch(tone){
            case GRAY: return new String[]{"Grayscale8","RGB24"};
            case BW: return new String[]{"BlackAndWhite1","Grayscale8","RGB24"};
            default: return new String[]{"RGB24"};
        }
    }
}

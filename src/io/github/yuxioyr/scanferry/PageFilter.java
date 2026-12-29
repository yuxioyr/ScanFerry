package io.github.yuxioyr.scanferry;

import java.util.Arrays;

/** Analyse a small preview. Coordinates below are relative to its centre. */
final class PageFilter {
    static final class Plan {
        final double degrees;
        final int left,top,right,bottom;
        Plan(double angle,int l,int t,int r,int b){
            degrees=angle;left=l;top=t;right=r;bottom=b;
        }
    }

    static int gray(int rgb){
        return (77*((rgb>>16)&255)+150*((rgb>>8)&255)+29*(rgb&255)+128)>>8;
    }
    static void convert(int[] row,ScanOptions.Tone tone,int threshold){
        if(tone==ScanOptions.Tone.COLOR) return;
        for(int i=0;i<row.length;i++){
            int value=gray(row[i]);
            if(tone==ScanOptions.Tone.BW) value=value<threshold ? 0 : 255;
            row[i]=0xff000000 | (value*0x010101);
        }
    }

    static int threshold(int[] gray){
        int[] histogram=new int[256];
        double sum=0;
        for(int g:gray){histogram[g]++;sum+=g;}
        int n=0,cut=168;
        double best=0,partial=0;
        for(int i=0;i<255;i++){
            n+=histogram[i];partial+=i*histogram[i];
            if(n==0 || n==gray.length) continue;
            double diff=partial/n-(sum-partial)/(gray.length-n);
            double score=diff*diff*n*(gray.length-n);
            if(score>best){best=score;cut=i+1;}
        }
        return Math.min(210,Math.max(120,cut));
    }

    // A line of text produces more coincident top edges after the correct rotation.
    private static double correction(int[] g,int w,int h){
        int[] xs=new int[36000],ys=new int[xs.length];
        int n=0;
        for(int y=h/20+1;y<h-h/20;y++) for(int x=w/20;x<w-w/20;x++){
            int i=y*w+x;
            if(g[i]<185 && g[i-w]-g[i]>45){
                if(n==xs.length) return 0; // noisy or photographic page
                xs[n]=x-w/2;ys[n]=y-h/2;n++;
            }
        }
        if(n<Math.max(80,w/2)) return 0;
        int[] bins=new int[2*(w+h)+8];
        double best=0,base=0;
        int winner=0;
        for(int step=-60;step<=60;step++){
            double slope=Math.tan(Math.toRadians(step/10.0));
            Arrays.fill(bins,0);
            double score=0;
            for(int i=0;i<n;i++){
                int bin=w+h+(int)Math.round(ys[i]+slope*xs[i]);
                score+=2*bins[bin]++ + bins[bin-1]+bins[bin+1];
            }
            if(step==0) base=score;
            if(score>best){best=score;winner=step;}
        }
        if(Math.abs(winner)<3 || Math.abs(winner)==60 || best<base*1.13 || best<5*n) return 0;
        return winner/10.0;
    }

    static Plan analyse(int[] g,int w,int h,boolean deskew,boolean crop){
        double angle=deskew ? correction(g,w,h) : 0;
        double sin=Math.sin(Math.toRadians(angle)),cos=Math.cos(Math.toRadians(angle));
        int halfW=(int)Math.ceil((w*cos+h*Math.abs(sin))/2);
        int halfH=(int)Math.ceil((h*cos+w*Math.abs(sin))/2);
        Plan full=new Plan(angle,-halfW,-halfH,halfW,halfH);
        if(!crop || w<40 || h<40) return full;

        int[] cols=new int[w],rows=new int[h];
        for(int y=0,i=0;y<h;y++) for(int x=0;x<w;x++,i++){
            if(g[i]<110){cols[x]++;rows[y]++;}
        }
        // Disregard continuous dark scanner borders, but never remove interior lines.
        int x0=0,x1=w,y0=0,y1=h;
        while(x0<w/4 && cols[x0]>h*.84) x0++;
        while(x1>w*3/4 && cols[x1-1]>h*.84) x1--;
        while(y0<h/4 && rows[y0]>w*.84) y0++;
        while(y1>h*3/4 && rows[y1-1]>w*.84) y1--;
        int left=halfW,top=halfH,right=-halfW,bottom=-halfH,count=0;
        for(int y=y0;y<y1;y++) for(int x=x0;x<x1;x++){
            int i=y*w+x;
            if(g[i]>218) continue;
            // Keep light pencil marks, rejecting isolated dust pixels.
            if(!(x>x0 && g[i-1]<=225 || x+1<x1 && g[i+1]<=225 ||
                y>y0 && g[i-w]<=225 || y+1<y1 && g[i+w]<=225)) continue;
            double u=x+.5-w*.5,v=y+.5-h*.5;
            int dx=(int)Math.floor(u*cos-v*sin),dy=(int)Math.floor(v*cos+u*sin);
            left=Math.min(left,dx);right=Math.max(right,dx+1);
            top=Math.min(top,dy);bottom=Math.max(bottom,dy+1);
            count++;
        }
        if(count<60 || right-left<w*.12 || bottom-top<h*.12) return full;
        int pad=Math.max(4,Math.min(w,h)/40);
        return new Plan(angle,Math.max(-halfW,left-pad),Math.max(-halfH,top-pad),
            Math.min(halfW,right+pad),Math.min(halfH,bottom+pad));
    }
}

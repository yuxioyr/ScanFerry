package io.github.yuxioyr.scanferry;

import java.util.Locale;

final class Lang {
    static volatile boolean chinese="zh".equals(Locale.getDefault().getLanguage());
    static void select(String choice){
        chinese="zh".equals(choice.isEmpty() ? Locale.getDefault().getLanguage() : choice);
    }
    static String tr(String zh,String en){return chinese ? zh : en;}
}

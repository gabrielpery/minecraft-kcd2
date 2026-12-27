package dev.minecome.hud;

import org.lwjgl.glfw.GLFW;

/** The launcher's own windowed guest only. No desktop window enumeration
 * or global input. A standalone client without a fixture remains visible. */
public final class GameplayWindowStartup {
    private GameplayWindowStartup(){}
    private static long hidden;
    private static int gains;

    static boolean eligible(boolean requested,boolean gameplay,boolean standalone,String fixture,
                            String run,long monitor,long sharedContext){
        return requested&&gameplay&&(!standalone||!fixture.isBlank())&&monitor==0&&sharedContext==0&&
                run.matches("[a-f0-9]{32}");
    }

    public static long create(int width,int height,CharSequence title,long monitor,long share){
        if(!eligible(Boolean.getBoolean("minecome.gameplayHiddenStart"),Boolean.getBoolean("minecome.gameplay"),
                Boolean.getBoolean("minecome.gameplayStandalone"),System.getProperty("minecome.gameplayFixture",""),
                System.getProperty("minecome.hudStreamRun",""),monitor,share))
            return GLFW.glfwCreateWindow(width,height,title,monitor,share);

        // Window.<init> calls glfwDefaultWindowHints at 203, then sets only
        // context hints. Restore the three defaults for any later windows.
        if(hidden!=0)throw new IllegalStateException("Gameplay window already created");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE,GLFW.GLFW_FALSE);
        GLFW.glfwWindowHint(GLFW.GLFW_FOCUSED,GLFW.GLFW_FALSE);
        GLFW.glfwWindowHint(GLFW.GLFW_FOCUS_ON_SHOW,GLFW.GLFW_FALSE);
        try{
            hidden=GLFW.glfwCreateWindow(width,height,title,monitor,share);
            if(hidden!=0&&(!unfocused(hidden)||GLFW.glfwGetWindowMonitor(hidden)!=0))
                throw new IllegalStateException("Expected an unfocused, hidden, windowed guest");
            return hidden;
        }finally{
            GLFW.glfwWindowHint(GLFW.GLFW_FOCUS_ON_SHOW,GLFW.GLFW_TRUE);
            GLFW.glfwWindowHint(GLFW.GLFW_FOCUSED,GLFW.GLFW_TRUE);
            GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE,GLFW.GLFW_TRUE);
        }
    }
    public static boolean initialFocus(boolean vanilla){
        return hidden==0?vanilla:!unfocused(hidden);
    }
    public static void observeFocus(boolean focused){if(focused&&hidden!=0)gains++;}
    static int focusGains(){return gains;}
    static boolean startedHidden(){return hidden!=0;}
    static boolean unfocused(long handle){
        return handle!=0&&handle==hidden&&GLFW.glfwGetWindowAttrib(handle,GLFW.GLFW_VISIBLE)==GLFW.GLFW_FALSE&&
                GLFW.glfwGetWindowAttrib(handle,GLFW.GLFW_FOCUSED)==GLFW.GLFW_FALSE;
    }
}

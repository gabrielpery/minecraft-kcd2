package dev.minecome.hud;

import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.AnvilScreen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.ItemStack;

/** Scoped keyboard capture for the real AnvilScreen field. Yarn 1.21.1+build.3
 * AnvilScreen.setup registers the name as a selectable TextFieldWidget and
 * installs the listener that sends RenameItemC2SPacket. Keep that listener,
 * its length limit and AnvilScreenHandler's validity checks authoritative. */
final class HudAnvilInput {
    static final String HINT="Enter to apply   Esc to undo";
    private AnvilScreen screen;
    private TextFieldWidget pressed,editing;
    private String original;
    private ItemStack left;

    boolean active(){return editing!=null;}
    boolean matches(String value){return active()&&value.equals(editing.getText());}
    void clear(){screen=null;pressed=editing=null;original=null;left=null;}
    void synchronize(Screen current){
        if(screen==null)return;
        var field=active()?editing:pressed;
        if(current!=screen||field==null||!screen.children().contains(field)||
                !ItemStack.areEqual(left,screen.getScreenHandler().getSlot(0).getStack()))clear();
    }
    void press(AnvilScreen current,double x,double y){
        clear();
        var input=current.getScreenHandler().getSlot(0).getStack();
        if(input.isEmpty())return;
        if(current.getFocused() instanceof TextFieldWidget field&&field.isActive()&&field.isMouseOver(x,y)){
            screen=current;pressed=field;left=input.copy();
        }
    }
    void release(double x,double y,int held){
        if(pressed==null)return;
        if(held!=0||!pressed.isMouseOver(x,y)||!pressed.isActive()){clear();return;}
        // Switch modes only after the matching mouse-up, so no physical
        // button can remain held while the host has keyboard-only capture.
        editing=pressed;pressed=null;original=editing.getText();
        editing.setCursorToEnd(false);editing.setSelectionEnd(0);
    }
    void input(HudInputProtocol.Event event){
        if(event.kind()==9){
            char[] characters=GameplayChatInput.characters(event.code());
            // TextFieldWidget.write clips complete surrogate pairs at the
            // 50-unit anvil limit. Two charTyped calls can send a half-name.
            if(characters.length==2)editing.write(new String(characters));
            else editing.charTyped(characters[0],0);
        }else if(event.kind()==10){
            switch(event.code()){
                case 13,27->{
                    if(event.code()==27)editing.setText(original);
                    editing.setCursorToEnd(false);
                    clear();
                }
                default->editing.keyPressed(GameplayChatInput.glfw(event.code()),0,0);
            }
        }else if(event.kind()==11)editing.keyReleased(GameplayChatInput.glfw(event.code()),0,0);
        else throw new IllegalArgumentException("Invalid anvil text event");
    }
}

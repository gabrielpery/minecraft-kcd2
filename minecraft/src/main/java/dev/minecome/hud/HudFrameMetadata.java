package dev.minecome.hud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** One frame owns its tree from capture through the GPU fence and the mailbox.
 * Observers still get the original text. Only saved evidence needs a mutable copy. */
final class HudFrameMetadata {
    static final int LIMIT=16_384;
    private final String text;
    private final JsonObject captured;

    private HudFrameMetadata(String text,JsonObject captured){
        this.text=text;
        this.captured=captured;
    }
    static HudFrameMetadata encoded(String text){
        if(text==null)throw new IllegalArgumentException("Missing frame metadata");
        return new HudFrameMetadata(text,null);
    }
    // Ownership transfers here. Producers never mutate a captured tree.
    // Most Play frames only use typed values, so don't format a JSON string
    // unless an observer requests it or a conservative size check is unsure.
    static HudFrameMetadata take(JsonObject captured){
        String encoded=remaining(captured,LIMIT,0)>=0?null:captured.toString();
        return new HudFrameMetadata(encoded,captured);
    }
    boolean withinLimit(){return text==null||text.length()<=LIMIT;}
    String text(){return text!=null?text:captured.toString();}
    // Keep the original limit in UTF-16 code units. Count a comma even
    // before the first entry and allow every string character to require
    // six characters of escaping. A negative result just takes the exact path.
    private static int remaining(JsonElement value,int left,int depth){
        if(depth>32||left<1)return -1;
        if(value.isJsonNull())return left-4;
        if(value.isJsonPrimitive()){
            var p=value.getAsJsonPrimitive();
            if(p.isBoolean())return left-5;
            if(p.isString())return stringBudget(p.getAsString(),left);
            var n=p.getAsNumber();
            if(n instanceof Integer||n instanceof Byte||n instanceof Short)return left-11;
            if(n instanceof Long)return left-20;
            if(n instanceof Float||n instanceof Double)return left-32;
            return -1;
        }
        left-=2;
        if(value.isJsonArray()){
            var a=value.getAsJsonArray();
            for(int i=0;i<a.size();i++){
                left=remaining(a.get(i),left-1,depth+1);
                if(left<0)return -1;
            }
        }else{
            for(var entry:value.getAsJsonObject().entrySet()){
                left=stringBudget(entry.getKey(),left-2);
                if(left<0)return -1;
                left=remaining(entry.getValue(),left,depth+1);
                if(left<0)return -1;
            }
        }
        return left;
    }
    private static int stringBudget(String s,int left){
        return left<2||s.length()>(left-2)/6?-1:left-2-s.length()*6;
    }
    JsonObject readOnly(){
        return captured!=null?captured:JsonParser.parseString(text).getAsJsonObject();
    }
}

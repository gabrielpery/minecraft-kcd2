package dev.minecome.hud;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** One frame owns its tree from capture through the GPU fence and the mailbox.
 * Observers still get the original text. Only saved evidence needs a mutable copy. */
final class HudFrameMetadata {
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
    // Ownership transfers here. Keep the exact serialized length check even
    // when there are no capture observers and nobody requests the text.
    static HudFrameMetadata take(JsonObject captured){
        return new HudFrameMetadata(captured.toString(),captured);
    }
    String text(){return text;}
    JsonObject readOnly(){
        return captured!=null?captured:JsonParser.parseString(text).getAsJsonObject();
    }
}

package dev.minecome.hud;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;

/** One reader thread, one atomic camera file. The returned bytes are read-only
 * by convention. Unchanged bytes return the previous snapshot, never a new
 * capture or a renewed deadline. No file handle survives the read. */
public final class HudCameraFile {
    private final byte[] buffer=new byte[HudMovementView.MAX_BYTES+1];
    private byte[] previous;

    public byte[] read(Path path)throws IOException{
        var info=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!info.isRegularFile()||info.isSymbolicLink()||info.size()>HudMovementView.MAX_BYTES)
            throw new IOException("Invalid or oversized camera file");
        // Rename may race with the attribute lookup. Refuse links on the open
        // itself and limit the bytes read from that handle independently.
        int length;
        try(var in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){
            length=in.readNBytes(buffer,0,buffer.length);
        }
        if(length>HudMovementView.MAX_BYTES)throw new IOException("Camera snapshot oversized");
        if(previous==null||previous.length!=length||!Arrays.equals(buffer,0,length,previous,0,length))
            previous=Arrays.copyOf(buffer,length);
        return previous;
    }
    public static String text(byte[] bytes)throws IOException{
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }
}

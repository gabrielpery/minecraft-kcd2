package dev.minecome.terrain;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.minecome.hud.HudInputProtocol;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Player feet and bounded scenery contacts in Minecraft coordinates. */
record GameplayScenerySample(long sample,long utcMs,double x,double y,double z,List<Point> points,boolean glide) {
    record Point(double x,double y,double z){}
    private static final Set<String> FIELDS=Set.of("schema","kind","run","world_id","patch_run","patch_sha256",
            "target_pid","target_start_filetime","sample","utc_ms","center","lower","upper");
    private static final int RAYS=32;
    private static final Pattern RING=Pattern.compile("[0-9a-f]{96}");

    GameplayScenerySample {points=List.copyOf(points);}

    static GameplayScenerySample parse(String text,GroundSurface current,HudInputProtocol.Identity id,String world,long now)throws IOException{
        if(text==null||text.length()>4096)throw new IOException("Missing or oversized scenery packet");
        try(var reader=new JsonReader(new StringReader(text))){
            reader.setLenient(false);
            var fields=new HashSet<String>();
            boolean glide=false;
            long sample=0,utc=0;Point center=null;String lower=null,upper=null;
            reader.beginObject();
            while(reader.hasNext()){
                String key=reader.nextName();
                if(key.equals("glide")){
                    if(glide||reader.peek()!=JsonToken.BOOLEAN||!reader.nextBoolean())
                        throw new IOException("Invalid or repeated scenery glide flag");
                    glide=true;
                    continue;
                }
                if(!FIELDS.contains(key)||!fields.add(key))throw new IOException("Unknown or repeated scenery field");
                switch(key){
                    case "sample" -> sample=positiveInteger(reader);
                    case "utc_ms" -> utc=positiveInteger(reader);
                    case "center" -> center=center(reader,current);
                    case "lower" -> lower=string(reader);
                    case "upper" -> upper=string(reader);
                    default -> {
                        boolean matches=switch(key){
                            case "schema" -> positiveInteger(reader)==1;
                            case "kind" -> string(reader).equals("minecome_gameplay_scenery_v1");
                            case "run" -> string(reader).equals(id.run());
                            case "world_id" -> string(reader).equals(world);
                            case "patch_run" -> string(reader).equals(current.run());
                            case "patch_sha256" -> string(reader).equals(current.sha256());
                            case "target_pid" -> positiveInteger(reader)==id.targetPid();
                            case "target_start_filetime" -> string(reader).equals(Long.toUnsignedString(id.targetStart()));
                            default -> false;
                        };
                        if(!matches)throw new IOException("Scenery identity differs: "+key);
                    }
                }
            }
            reader.endObject();
            if(!fields.equals(FIELDS)||reader.peek()!=JsonToken.END_DOCUMENT)throw new IOException("Incomplete or trailing scenery packet");
            if(now<0||now-utc>1500||utc-now>50)throw new IOException("Scenery source time outside window");
            var points=new ArrayList<Point>(2*RAYS);
            // Glide doubles the distance unit and interleaves the upper rays halfway between the lower rays.
            int unitMm=glide?2:1;
            decodeRing(lower,center,glide?.20:.85,0,unitMm,points);
            decodeRing(upper,center,glide?.48:1.55,glide?Math.PI/RAYS:0,unitMm,points);
            return new GameplayScenerySample(sample,utc,center.x(),center.y(),center.z(),points,glide);
        }catch(RuntimeException e){throw new IOException("Invalid scenery packet",e);}
    }
    private static String string(JsonReader reader)throws IOException{
        if(reader.peek()!=JsonToken.STRING)throw new IOException("Scenery string required");
        return reader.nextString();
    }
    private static long positiveInteger(JsonReader reader)throws IOException{
        if(reader.peek()!=JsonToken.NUMBER)throw new IOException("Scenery integer required");
        long value=Long.parseLong(reader.nextString());
        if(value<=0)throw new IOException("Positive scenery integer required");
        return value;
    }
    private static Point center(JsonReader reader,GroundSurface current)throws IOException{
        var axes=new HashSet<String>();
        double x=0,y=0,z=0;
        reader.beginObject();
        while(reader.hasNext()){
            String axis=reader.nextName();
            if(!axes.add(axis)||reader.peek()!=JsonToken.NUMBER)throw new IOException("Repeated or nonnumeric scenery coordinate");
            // Inverse of GameplayMovement.nativeVector. Host Z is up and Y is north.
            switch(axis){
                case "x" -> x=reader.nextDouble()-current.centerX();
                case "y" -> z=current.centerY()-reader.nextDouble();
                case "z" -> y=reader.nextDouble()-current.centerZ();
                default -> throw new IOException("Unknown scenery coordinate");
            }
        }
        reader.endObject();
        if(axes.size()!=3||!(Math.abs(x)<=8196&&Math.abs(z)<=8196&&Math.abs(y)<=256))
            throw new IOException("Invalid scenery center");
        return new Point(x,y+GroundPatch.ANCHOR_Y,z);
    }
    private static void decodeRing(String ring,Point center,double height,double offset,int unitMm,List<Point> points)throws IOException{
        if(!RING.matcher(ring).matches())throw new IOException("Invalid scenery ring encoding");
        for(int i=0;i<RAYS;i++){
            int units=Integer.parseInt(ring,3*i,3*i+3,16);
            if(units==0)continue;
            int mm=units*unitMm;
            if(mm<50||units>3500)throw new IOException("Invalid scenery ray distance");
            double distance=mm/1000.0,angle=i*(2*Math.PI/RAYS)+offset;
            points.add(new Point(center.x()+distance*Math.cos(angle),center.y()+height,center.z()-distance*Math.sin(angle)));
        }
    }
}

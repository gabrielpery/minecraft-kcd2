package dev.minecome.hud;

import java.nio.*;
import java.util.*;

/** Pure, bounded reverse-input wire validation; no native or game calls. */
public final class HudInputProtocol {
    public static final int MAPPING_BYTES=2816, HEADER_BYTES=256, CAPACITY=64, RECORD_BYTES=40;
    public record Identity(String run,int producerPid,long producerStart,int targetPid,long targetStart,long expires) {
        public Identity {
            if(run==null || !run.matches("[0-9a-f]{32}") || producerPid<=0 || producerStart<=0 || targetPid<=0 || targetStart<=0 || expires<=0)
                throw new IllegalArgumentException("Invalid input identity");
        }
        public String mapping(){return "Local\\MineComeHudInput_"+run;}
        public String mutex(){return "Local\\MineComeHudInputLock_"+run;}
        public String inputReadyName(){return "Local\\MineComeHudInputReady_"+run;}
    }
    /** Play-only lifecycle edges. Zero drops all controls, one permits fresh edges. */
    public static final int FOCUS=12;
    public record Event(long sequence,long capturedUtcMs,int kind,int code,float x,float y,int value) {}
    /** KCD render basis only. No input sequence, aim, position or gameplay authority. */
    public record Orientation(long capturedUtcMs,double fx,double fy,double fz,double ux,double uy,double uz) {
        boolean fresh(long now){return capturedUtcMs<=now && capturedUtcMs>=now-100;}
    }
    public record Snapshot(long lastSequence,long heartbeat,int hostState,List<Event> events,Orientation orientation) {}
    private HudInputProtocol(){}
    private static double snorm(ByteBuffer b,int offset){
        short value=b.getShort(offset);
        if(value==Short.MIN_VALUE)throw new IllegalArgumentException("Invalid orientation component");
        return value/32767.0;
    }
    private static Orientation decodeOrientation(ByteBuffer b,boolean activeChat,long heartbeat,long now){
        // The host owns bytes 104..127. All-zero is the original empty extension.
        if(b.getLong(104)==0 && b.getLong(112)==0 && b.getLong(120)==0)return null;
        if(!activeChat || b.getInt(104)!=0x3156434d) // MCV1 little-endian
            throw new IllegalArgumentException("Nonzero host reserved bytes");
        long captured=b.getLong(108);
        double fx=snorm(b,116),fy=snorm(b,118),fz=snorm(b,120);
        double ux=snorm(b,122),uy=snorm(b,124),uz=snorm(b,126);
        if(captured<=0 || captured>heartbeat || heartbeat-captured>100 ||
                Math.abs(fx*fx+fy*fy+fz*fz-1)>=.02 || Math.abs(ux*ux+uy*uy+uz*uz-1)>=.02 ||
                Math.abs(fx*ux+fy*uy+fz*uz)>.02)
            throw new IllegalArgumentException("Invalid render orientation");
        var sample=new Orientation(captured,fx,fy,fz,ux,uy,uz);
        return sample.fresh(now)?sample:null;
    }
    public static void validateEvent(Event e,long now,boolean fresh) {
        validateEvent(e,now,fresh,false);
    }
    public static void validateEvent(Event e,long now,boolean fresh,boolean movement) {
        validateEvent(e,now,fresh,movement,false);
    }
    public static void validateEvent(Event e,long now,boolean fresh,boolean movement,boolean blocks) {
        validateEvent(e,now,fresh,movement,blocks,false);
    }
    public static void validateEvent(Event e,long now,boolean fresh,boolean movement,boolean blocks,boolean chat) {
        if(chat&&(!movement||!blocks))throw new IllegalArgumentException("Chat requires gameplay world controls");
        if(e.sequence()<=0 || e.capturedUtcMs()<=0 || e.kind()<1 || e.kind()>(chat?FOCUS:blocks?8:6) || !Float.isFinite(e.x()) || !Float.isFinite(e.y()) || e.x()<0 || e.x()>1 || e.y()<0 || e.y()>1)
            throw new IllegalArgumentException("Invalid input record");
        if(fresh && (e.capturedUtcMs()<now-250 || e.capturedUtcMs()>now+100))throw new IllegalArgumentException("Stale/future input event");
        if(e.kind()<=2) {
            if(!((e.code()>=0x31 && e.code()<=0x39) || e.code()==0x45 || e.code()==0x1b || (movement && HudMovementKeys.movement(e.code())) || (chat&&(GameplayChatInput.opens(e.code())||e.code()==0x10||e.code()==0x11||e.code()==0x70||e.code()==0x74||GameplayItemKeys.handles(e.code())))) || e.x()!=0 || e.y()!=0 || e.value()!=0)
                throw new IllegalArgumentException("Invalid input key");
        }else if(e.kind()==3) {
            if(e.code()!=0 || e.value()!=0)throw new IllegalArgumentException("Invalid pointer move");
        }else if(e.kind()==4 || e.kind()==5) {
            if(e.code()<0 || e.code()>1 || e.value()!=0)throw new IllegalArgumentException("Invalid pointer button");
        }else if(e.kind()==9){
            if(!chat||!GameplayChatInput.scalar(e.code())||e.x()!=0||e.y()!=0||e.value()!=0)throw new IllegalArgumentException("Invalid chat text scalar");
        }else if(e.kind()==FOCUS){
            if(!chat||e.code()<0||e.code()>1||e.x()!=0||e.y()!=0||e.value()!=0)throw new IllegalArgumentException("Invalid focus change");
        }else if(e.kind()>=10){
            if(!chat||!GameplayChatInput.editKey(e.code())||e.x()!=0||e.y()!=0||e.value()!=0)throw new IllegalArgumentException("Invalid chat edit key");
        }else if(e.kind()>=7){
            if(!blocks||e.code()<0||e.code()>(chat?2:1)||e.x()!=0||e.y()!=0||e.value()!=0)throw new IllegalArgumentException("Invalid world button");
        }else if((e.code()!=0&&!(chat&&e.code()==1&&e.x()==0&&e.y()==0))||
                e.value()==0||e.value()< -16||e.value()>16)throw new IllegalArgumentException("Invalid wheel");
    }
    public static Snapshot decode(byte[] bytes,Identity id,long lastFetched,long now,int previousHostState) {
        return decode(bytes,id,lastFetched,now,previousHostState,false);
    }
    public static Snapshot decode(byte[] bytes,Identity id,long lastFetched,long now,int previousHostState,boolean movement) {
        return decode(bytes,id,lastFetched,now,previousHostState,movement,false);
    }
    public static Snapshot decode(byte[] bytes,Identity id,long lastFetched,long now,int previousHostState,boolean movement,boolean gameplay) {
        return decode(bytes,id,lastFetched,now,previousHostState,movement,gameplay,false);
    }
    public static Snapshot decode(byte[] bytes,Identity id,long lastFetched,long now,int previousHostState,boolean movement,boolean gameplay,boolean blocks) {
        return decode(bytes,id,lastFetched,now,previousHostState,movement,gameplay,blocks,false);
    }
    /** Per-reader snapshot history. A consumed record's validity depends
     * only on its bytes and the fixed profile. Live fields, including
     * orientation, sequence, acknowledgement and heartbeat, are rechecked
     * on every poll. Never retain the caller's writable mapping as proof. */
    static final class Decoder {
        final byte[] bytes=new byte[MAPPING_BYTES];
        private final ByteBuffer buffer=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        private final byte[] history=new byte[MAPPING_BYTES-HEADER_BYTES];
        private final Identity id;
        private final boolean movement,gameplay,blocks,chat;
        private long validated=-1;

        Decoder(Identity id,boolean movement,boolean gameplay,boolean blocks,boolean chat){
            this.id=id;this.movement=movement;this.gameplay=gameplay;this.blocks=blocks;this.chat=chat;
        }
        Snapshot poll(long lastFetched,long now,int previousHostState){
            return decode(bytes,id,lastFetched,now,previousHostState,movement,gameplay,blocks,chat,this);
        }
        private boolean unchanged(int from,int to){
            return Arrays.equals(bytes,HEADER_BYTES+from,HEADER_BYTES+to,history,from,to);
        }
        private int reusable(long lastFetched,long first,int count){
            if(count==0||validated!=lastFetched)return 0;
            if(count==CAPACITY)return unchanged(0,history.length)?count:0;
            // A wrapped history can straddle the last and first ring slots.
            int start=(int)((first-1)%CAPACITY)*RECORD_BYTES;
            int end=start+count*RECORD_BYTES;
            if(!unchanged(start,Math.min(end,history.length)))return 0;
            return end<=history.length||unchanged(0,end-history.length)?count:0;
        }
        private void remember(long last){
            System.arraycopy(bytes,HEADER_BYTES,history,0,history.length);
            validated=last;
        }
    }
    private static boolean matches(byte[] bytes,int start,String ascii){
        for(int i=0;i<ascii.length();i++)if(bytes[start+i]!=ascii.charAt(i))return false;
        return true;
    }
    public static Snapshot decode(byte[] bytes,Identity id,long lastFetched,long now,int previousHostState,boolean movement,boolean gameplay,boolean blocks,boolean chat) {
        return decode(bytes,id,lastFetched,now,previousHostState,movement,gameplay,blocks,chat,null);
    }
    private static Snapshot decode(byte[] bytes,Identity id,long lastFetched,long now,int previousHostState,
                                   boolean movement,boolean gameplay,boolean blocks,boolean chat,Decoder decoder) {
        if(blocks&&(!movement||!gameplay))throw new IllegalArgumentException("World buttons require gameplay movement");
        if(chat&&(!blocks||!movement||!gameplay))throw new IllegalArgumentException("Chat requires gameplay block controls");
        if(bytes.length!=MAPPING_BYTES || lastFetched<0 || previousHostState<0 || previousHostState>2 || now<=250 || now>Long.MAX_VALUE-180_000 || now>=id.expires())
            throw new IllegalArgumentException("Invalid input mapping/time/lease");
        var b=decoder==null?ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN):decoder.buffer;
        int profile=chat?6:blocks?5:gameplay?(movement?4:3):(movement?2:1);
        if(!matches(bytes,0,"MCHUDI0") || bytes[7]!='0'+profile || b.getInt(8)!=profile || b.getInt(12)!=MAPPING_BYTES ||
                !matches(bytes,16,id.run()) || b.getInt(48)!=id.producerPid() || b.getInt(52)!=id.targetPid() ||
                b.getLong(56)!=id.producerStart() || b.getLong(64)!=id.targetStart() || b.getLong(72)!=id.expires())throw new IllegalArgumentException("Input mapping identity differs");
        for(int i=156;i<256;i++)if(bytes[i]!=0)throw new IllegalArgumentException("Nonzero guest reserved bytes");
        long last=b.getLong(80),heartbeat=b.getLong(88);int state=b.getInt(96),retained=b.getInt(100);
        if(last<lastFetched || last<0 || last-lastFetched>CAPACITY || retained!=(int)Math.min(last,CAPACITY) || state<previousHostState || state<0 || state>2 || (state==0 && last!=0))
            throw new IllegalArgumentException("Input state/sequence/overflow differs");
        // Waiting owns no input. A real fresh heartbeat must return before arming,
        // but startup scheduling gaps do not consume the only activation.
        if(heartbeat<=0 || heartbeat>now+100 || (state==1 && heartbeat<now-250))throw new IllegalArgumentException("Stale/future host heartbeat");
        var orientation=decodeOrientation(b,chat && state==1,heartbeat,now);
        long acknowledged=b.getLong(128),ackTime=b.getLong(136);int guest=b.getInt(144),screen=b.getInt(148),slot=b.getInt(152);
        if(guest<0 || guest>2 || screen<0 || screen>(chat?2:1) || slot<0 || slot>8 || acknowledged<0 || acknowledged>last ||
                (guest==0 && (acknowledged!=0 || ackTime!=0 || screen!=0 || slot!=0)) || (guest!=0 && (ackTime<=0 || ackTime>now+100)))
            throw new IllegalArgumentException("Invalid guest acknowledgement");
        int unseen=(int)(last-lastFetched);
        List<Event> events=state==1&&unseen!=0?new ArrayList<>(unseen):List.of();
        long first=last-retained+1;
        int skip=decoder==null?0:decoder.reusable(lastFetched,first,retained-unseen);
        for(int i=skip;i<retained;i++) {
            long seq=first+i;int at=HEADER_BYTES+(int)((seq-1)%CAPACITY)*RECORD_BYTES;
            var event=new Event(b.getLong(at),b.getLong(at+8),b.getInt(at+16),b.getInt(at+20),b.getFloat(at+24),b.getFloat(at+28),b.getInt(at+32));
            if(event.sequence()!=seq || b.getInt(at+36)!=0)throw new IllegalArgumentException("Missing/replaced input sequence or reserved record");
            validateEvent(event,now,state!=2 && seq>lastFetched,movement,blocks,chat);
            if(state==1 && seq>lastFetched)events.add(event);
        }
        // Commit only a complete, validated poll. A rejected mapping
        // cannot become the trusted history of a subsequent read.
        if(decoder!=null&&skip!=retained)decoder.remember(last);
        return new Snapshot(last,heartbeat,state,List.copyOf(events),orientation);
    }
}

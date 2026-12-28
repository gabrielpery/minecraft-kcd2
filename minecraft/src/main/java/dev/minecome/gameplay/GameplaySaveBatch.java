package dev.minecome.gameplay;

/** A finite turn of the server's shutdown queue. Re-enqueued work stays
 * on the original FIFO until the server can run its other tasks. */
public final class GameplaySaveBatch {
    private int left;

    public GameplaySaveBatch(int queued){left=queued;}

    public boolean allowPoll(){
        if(left<=0)return false;
        --left;
        return true;
    }
}

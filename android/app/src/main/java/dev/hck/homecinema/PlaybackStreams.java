package dev.hck.homecinema;

import java.io.*;
import java.util.*;

/** Gate media reads independently of general gateway sockets: at most two
 * globally and one per TV. Exact revocation aborts the actual socket. */
final class PlaybackStreams {
    private final Map<String,Lease> active=new HashMap<>();
    private boolean closed;
    synchronized Lease acquire(String tv,String session,Runnable abort){
        if(closed||abort==null||active.size()>=2||active.containsKey(tv))return null;
        Lease lease=new Lease(tv,session,abort);
        active.put(tv,lease);return lease;
    }
    void invalidate(String tv){
        Lease old;
        synchronized(this){old=active.remove(tv);}
        if(old!=null)old.abort();
    }
    void invalidateSession(String tv,String session){
        Lease old;
        synchronized(this){
            old=active.get(tv);
            if(old==null||!old.session.equals(session))return;
            active.remove(tv);
        }
        old.abort();
    }
    void abortAll(){retire(false);}
    void close(){retire(true);}
    private void retire(boolean permanently){
        List<Lease> old;
        synchronized(this){if(permanently)closed=true;old=new ArrayList<>(active.values());active.clear();}
        for(Lease lease:old)lease.abort();
    }
    final class Lease {
        final String tv,session;
        private final Runnable abortSocket;
        private volatile boolean live=true;
        Lease(String tv,String session,Runnable abort){this.tv=tv;this.session=session;abortSocket=abort;}
        boolean live(){return live;}
        void close(){
            live=false;
            synchronized(PlaybackStreams.this){if(active.get(tv)==this)active.remove(tv);}
        }
        void abort(){close();try{abortSocket.run();}catch(RuntimeException ignored){}}
        InputStream wrap(InputStream input){
            return new FilterInputStream(input){
                @Override public void close()throws IOException{try{super.close();}finally{Lease.this.close();}}
            };
        }
    }
}

package dev.hck.homecinema;

import android.content.SharedPreferences;
import java.io.IOException;
import java.util.Map;

/** Bounded ticket + staged key. Never replace a working binding on a lost enrollment response. */
final class Enrollment {
    static final long TICKET_MS=120000L, KEY_MS=600000L;
    private static boolean token(String key){return key!=null&&key.matches("[0-9a-f]{64}");}
    private static boolean idOk(String id){return id!=null&&id.matches("[0-9a-f]{32}");}
    private static void clearStage(SharedPreferences p,SharedPreferences.Editor edit,String id){
        String ticket=p.getString("pendingTicket."+id,"");
        if(token(ticket))edit.remove("ticket."+ticket).remove("expires."+ticket);
        edit.remove("pendingTicket."+id).remove("pendingKey."+id).remove("pendingExpires."+id);
    }
    static synchronized void issue(SharedPreferences p,String id,String ticket,long now)throws IOException{
        if(!idOk(id)||!token(ticket))throw new IOException("Некорректная привязка ТВ");
        SharedPreferences.Editor edit=p.edit();
        clearStage(p,edit,id);
        for(Map.Entry<String,?> en:p.getAll().entrySet()){
            if(en.getKey().startsWith("ticket.")){
                String t=en.getKey().substring(7);
                if(id.equals(en.getValue())||p.getLong("expires."+t,0)<now)
                    edit.remove(en.getKey()).remove("expires."+t);
            }else if(en.getKey().startsWith("pendingExpires.")&&en.getValue() instanceof Long
                &&(Long)en.getValue()<now){
                clearStage(p,edit,en.getKey().substring(15));
            }
        }
        // A fresh explicit repair invalidates earlier pending credentials, not the
        // already authenticated key. Only the first request with a staged key commits.
        if(!edit.putString("ticket."+ticket,id).putLong("expires."+ticket,now+TICKET_MS)
            .remove("ack."+id).commit())throw new IOException("Не удалось сохранить билет привязки");
    }
    static synchronized boolean ticketValid(SharedPreferences p,String id,String ticket,long now){
        return idOk(id)&&token(ticket)&&id.equals(p.getString("ticket."+ticket,""))&&
            p.getLong("expires."+ticket,0)>=now;
    }
    static synchronized String redeem(SharedPreferences p,String id,String ticket,long now){
        if(!idOk(id)||!token(ticket)||!id.equals(p.getString("ticket."+ticket,""))||
            p.getLong("expires."+ticket,0)<now)return null;
        if(ticket.equals(p.getString("pendingTicket."+id,""))){
            String key=p.getString("pendingKey."+id,"");
            return token(key)&&p.getLong("pendingExpires."+id,0)>=now?key:null;
        }
        String key=Identity.token();
        if(!p.edit().putString("pendingTicket."+id,ticket).putString("pendingKey."+id,key)
                .putLong("pendingExpires."+id,now+KEY_MS).commit())return null;
        return key;
    }
    /** 0 denied, 1 existing key, 2 staged key committed. */
    static synchronized int authorize(SharedPreferences p,String id,String key,long now){
        if(!idOk(id)||!token(key))return 0;
        if(key.equals(p.getString("key."+id,"")))return 1;
        if(!key.equals(p.getString("pendingKey."+id,""))||
            p.getLong("pendingExpires."+id,0)<now)return 0;
        SharedPreferences.Editor edit=p.edit().putString("key."+id,key).remove("ack."+id);
        clearStage(p,edit,id);
        return edit.commit()?2:0;
    }
    static synchronized boolean forget(SharedPreferences p,String id){
        if(!idOk(id))return false;
        SharedPreferences.Editor edit=p.edit().remove("key."+id).remove("ack."+id);
        clearStage(p,edit,id);
        for(Map.Entry<String,?> en:p.getAll().entrySet())
            if(en.getKey().startsWith("ticket.")&&id.equals(en.getValue()))
                edit.remove(en.getKey()).remove("expires."+en.getKey().substring(7));
        return edit.commit();
    }
}

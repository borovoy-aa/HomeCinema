package dev.hck.homecinema;

/** Activity-main-thread gate: an actual external parser launch earns exactly
 * one source refresh on return. Ordinary phone resume does not query Prowlarr. */
final class ParserReturnGate {
    private boolean pending;
    void opening(){pending=true;}
    void failed(){pending=false;}
    boolean check(boolean onlyAfterReturn){
        if(onlyAfterReturn&&!pending)return false;
        pending=false;
        return true;
    }
}

package io.github.seancheung.airplayer.service;
public final class ControlProtocolTest {
    private static void check(boolean truth){if(!truth)throw new AssertionError();}
    public static void main(String[] args){
        String owner=ControlProtocol.OWNER_SHA256,tv=ControlProtocol.TV_PACKAGE;
        check(ControlProtocol.validRequest("status","1",false));check(ControlProtocol.validRequest("stop","1",false));
        for(String method:new String[]{null,"","open","start","shell","status ","STATUS","getPin","install"})
            check(!ControlProtocol.validRequest(method,"1",false));
        for(String v:new String[]{null,"0","2","01","1 ","",owner})check(!ControlProtocol.validRequest("status",v,false));
        check(!ControlProtocol.validRequest("stop","1",true));
        check(ControlProtocol.validOpen(ControlProtocol.OPEN,false)&&!ControlProtocol.validOpen(ControlProtocol.OPEN,true));
        check(!ControlProtocol.validOpen("android.intent.action.MAIN",false));
        check(ControlProtocol.callerAllowed(tv,10123,10123,new String[]{tv},owner,owner));
        check(!ControlProtocol.callerAllowed("other",10123,10123,new String[]{tv},owner,owner));
        check(!ControlProtocol.callerAllowed(tv,2000,10123,new String[]{tv},owner,owner));
        check(!ControlProtocol.callerAllowed(tv,10123,10123,new String[]{tv,"other"},owner,owner));
        check(!ControlProtocol.callerAllowed(tv,10123,10123,new String[]{tv},"wrong",owner));
        check(!ControlProtocol.callerAllowed(tv,10123,10123,new String[]{tv},owner,"wrong"));
        check(!ControlProtocol.callerAllowed(tv,10123,10123,null,owner,owner));
        check(ControlProtocol.state(ControlProtocol.LISTENING,false,true)==ControlProtocol.MEDIA);
        check(ControlProtocol.state(ControlProtocol.LISTENING,true,false)==ControlProtocol.PIN);
        check(ControlProtocol.state(ControlProtocol.LISTENING,false,false)==ControlProtocol.LISTENING);
        check(ControlProtocol.state(ControlProtocol.STOPPED,true,true)==ControlProtocol.STOPPED);
        check(ControlProtocol.discovery(ControlProtocol.STARTING,3)==0);
        check(ControlProtocol.discovery(ControlProtocol.MEDIA,3)==3);
        check(ControlProtocol.discovery(ControlProtocol.LISTENING,1)==1);
        check(ControlProtocol.discovery(ControlProtocol.LISTENING,4)==0);
        check(ControlProtocol.state(999,true,true)==ControlProtocol.ERROR);
        Object t=new Object();check(ControlProtocol.sameStop(t,t,3,3));
        check(!ControlProtocol.sameStop(t,t,3,4));check(!ControlProtocol.sameStop(t,new Object(),3,3));
        check(!ControlProtocol.sameStop(null,null,3,3));
        System.out.println("Control protocol: fixed status/stop/open, exact sole UID/package and both owner certificates, bounded honest state, stale stop rejected");
    }
}

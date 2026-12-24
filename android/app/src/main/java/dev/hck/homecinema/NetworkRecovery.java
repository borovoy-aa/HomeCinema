package dev.hck.homecinema;

// An outage cannot restart a healthy service. At most one automatic retry per
// explicit server start/apply, only if the user still wants the module and no
// worker is busy. The next network flap does not reset this budget.
final class NetworkRecovery {
    private boolean lost,used;
    void reset(){lost=false;used=false;}
    void lost(boolean wanted){if(wanted)lost=true;}
    boolean shouldRetry(boolean wanted,boolean ready,boolean busy){
        if(!wanted||ready){lost=false;return false;}
        if(lost&&!used&&!busy){lost=false;used=true;return true;}
        return false;
    }
}

package dev.hck.homecinema;
public class NetworkRecoveryTest{
    public static void main(String[] args){
        NetworkRecovery r=new NetworkRecovery();
        assert !r.shouldRetry(true,false,false);
        r.lost(true);
        assert !r.shouldRetry(true,true,false); // healthy service is not restarted
        assert !r.shouldRetry(true,false,false);
        r.lost(true);
        assert !r.shouldRetry(true,false,true); // wait for the running job to finish
        assert r.shouldRetry(true,false,false);
        r.lost(true);
        assert !r.shouldRetry(true,false,false); // no loop across repeated outages
        r.reset();
        r.lost(true);
        assert !r.shouldRetry(false,false,false); // explicit stop wins
        assert !r.shouldRetry(true,false,false);
        r.reset();
        r.lost(true);
        assert r.shouldRetry(true,false,false);
        System.out.println("Online recovery: healthy stays running, busy waits, one bounded retry, stop wins");
    }
}

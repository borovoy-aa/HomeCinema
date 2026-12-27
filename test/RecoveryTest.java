package dev.hck.homecinema;
public final class RecoveryTest {
    public static void main(String[] args){
        RetryBudget b=new RetryBudget(),other=new RetryBudget();
        assert b.take(1000); // initial explicit start
        assert !b.take(2000)&&b.waitMillis(2000)==5000;
        assert !b.take(6999)&&b.take(7000);
        assert !b.take(8000)&&!b.take(27999)&&b.take(28000);
        assert !b.take(29000)&&!b.take(88999)&&b.take(89000);
        assert b.exhausted()&&b.attempts()==3&&!b.take(9999999);
        assert other.take(9999999)&&other.attempts()==0; // unrelated module
        b.healthy(10000000);b.healthy(10599999);assert b.exhausted();
        b.unhealthy();b.healthy(10600000);b.healthy(11200000);
        assert !b.exhausted()&&b.attempts()==0&&!b.take(11200001)&&b.take(11205001);
        b.reset();assert b.take(11205002);
        b.markStarted();assert !b.take(1000)&&!b.take(5999);
        // No automatic refill after an outage or overdue recovery window.
        b.unhealthy();assert !b.take(601000)&&b.exhausted();
        b.reset();assert b.take(1);assert !b.take(2);
        b.healthy(3);assert !b.take(4)&&b.take(5004);
        assert InstallResult.message(21).contains("библиотеки");
        assert InstallResult.message(22).contains("загрузка");
        assert InstallResult.message(23).contains("контрольная сумма");
        assert InstallResult.message(24).contains("распаковки");
        assert InstallResult.message(25).contains("структура");
        assert InstallResult.message(999).contains("не завершена");
        System.out.println("Bounded restarts, healthy interval, manual reset and safe installer messages OK");
    }
}

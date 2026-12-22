package dev.hck.homecinema;
public final class RecoveryTest {
    public static void main(String[] args){
        RetryBudget b=new RetryBudget();
        assert b.take(1000);
        assert !b.take(30999);
        assert b.take(31000);
        assert !b.take(90999);
        assert b.take(91000);
        assert b.take(211000);
        assert !b.take(9999999) && b.exhausted();
        b.healthy(10000000);b.healthy(10599999);assert b.exhausted();
        b.unhealthy();b.healthy(10600000);b.healthy(11200000);
        assert !b.exhausted()&&b.take(11200000);
        b.reset();assert b.take(11200001);
        assert InstallResult.message(21).contains("библиотеки");
        assert InstallResult.message(22).contains("загрузка");
        assert InstallResult.message(23).contains("контрольная сумма");
        assert InstallResult.message(24).contains("распаковки");
        assert InstallResult.message(25).contains("структура");
        assert InstallResult.message(999).contains("не завершена");
        System.out.println("Bounded restarts, healthy interval, manual reset and safe installer messages OK");
    }
}

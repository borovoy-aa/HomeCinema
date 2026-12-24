package dev.hck.homecinema;
import java.util.Map;
public final class StatusMetricsTest {
    public static void main(String[] args){
        String msg=StatusMetrics.describe(Map.of(
            "appCpu",6.1,"appRssMb",320,"ramFreeMb",1000,"rxMbps",2.22,
            "txMbps",0.06,"private","secret","ip","192.168.0.3"));
        assert msg.contains("CPU NODE01: 6%") && msg.contains("RSS: 320 МБ");
        assert msg.contains("Приём 2.2 / передача 0.1");
        assert !msg.contains("secret") && !msg.contains("192.168");
        msg=StatusMetrics.describe(Map.of("appCpu",Double.NaN,"rxMbps",-1));
        assert msg.contains("CPU NODE01: —%") && msg.contains("Приём — / передача —");
        System.out.println("Lock-screen metric summary has only bounded numeric fields");
    }
}

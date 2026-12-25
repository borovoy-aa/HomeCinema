package dev.hck.homecinema;
public final class PanelRenewalTest {
    public static void main(String[] args){
        long day=PanelRenewal.DAY,now=200*day,mono=1000;
        assert PanelRenewal.needsRenewal(false,now+180*day,now,mono,mono);
        assert !PanelRenewal.needsRenewal(true,now+180*day,now,mono,mono+day);
        assert !PanelRenewal.needsRenewal(true,now+3*day,now,mono,mono+8000);
        assert PanelRenewal.needsRenewal(true,now+3*day,now,mono,mono+day);
        assert PanelRenewal.needsRenewal(true,now,now,mono,mono+8000);
        System.out.println("Panel renewal: valid short CA leaf throttled, ordinary/expired/down and daily cases verified");
    }
}

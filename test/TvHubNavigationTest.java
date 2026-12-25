package dev.hck.tv;
public final class TvHubNavigationTest {
    public static void main(String[] args) {
        TvHubNavigation navigation=new TvHubNavigation();
        navigation.launch(null);
        assert navigation.exitTarget()==TvHubNavigation.ExitTarget.ANDROID_HOME;
        navigation.launch("other");
        assert !navigation.save();
        navigation.launch(TvHubNavigation.HUB_ORIGIN);
        assert navigation.exitTarget()==TvHubNavigation.ExitTarget.HUB;
        TvHubNavigation recreated=new TvHubNavigation();
        recreated.restore(navigation.save());
        assert recreated.exitTarget()==TvHubNavigation.ExitTarget.HUB;
        navigation.launch(null); // phone's explicit Cinema re-open restores legacy origin
        assert navigation.exitTarget()==TvHubNavigation.ExitTarget.ANDROID_HOME;
        navigation.launch(TvHubNavigation.HUB_ORIGIN); // hub re-enters existing Cinema task
        assert navigation.exitTarget()==TvHubNavigation.ExitTarget.HUB;
        System.out.println("TV hub navigation: direct legacy exit, hub exit, recreation and relaunch OK");
    }
}

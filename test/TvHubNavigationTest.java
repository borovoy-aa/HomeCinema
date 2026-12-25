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
        for(int[] display:new int[][]{{960,540},{1280,720},{1920,1080},{800,450}}){
            TvHubLayout layout=new TvHubLayout(display[0],display[1]);
            assert layout.scale>=.76f&&layout.scale<=1.65f;
            assert layout.sidePadding()>=Math.round(display[0]*.055f);
            assert display[0]-2*layout.sidePadding()>=300;
            assert layout.verticalPadding()>=18;
            assert layout.unit(108)>layout.unit(60);
        }
        System.out.println("TV hub: direct/hub exit, recreation, relaunch, 720p/1080p safe layout geometry OK");
    }
}

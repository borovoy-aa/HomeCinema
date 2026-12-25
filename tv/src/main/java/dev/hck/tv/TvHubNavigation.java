package dev.hck.tv;

/** Navigation hint only; it never grants media or network authorization. */
public final class TvHubNavigation {
    public static final String EXTRA_ORIGIN="dev.hck.tv.extra.OPEN_ORIGIN";
    public static final String HUB_ORIGIN="node01-hub-v1";
    public static final String SAVED_RETURN="node01.returnToHub";
    public enum ExitTarget { HUB, ANDROID_HOME }
    private boolean fromHub;

    public void launch(String origin) { fromHub=HUB_ORIGIN.equals(origin); }
    public void restore(boolean returnToHub) { fromHub=returnToHub; }
    public boolean save() { return fromHub; }
    public ExitTarget exitTarget() { return fromHub?ExitTarget.HUB:ExitTarget.ANDROID_HOME; }
}

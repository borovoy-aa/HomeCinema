package dev.hck.homecinema;
public final class RootPreflightTest {
    private static void need(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        String start="noise\\nNODE01_BEGIN\\n".replace("\\n","\n");
        String end="NODE01_END\n";
        var ok=RootPreflight.parse(start+"root=yes\ncap=0000000000001000\nqueue=yes\nowner=yes\niptables=yes\nnfqueue=yes\n"+end);
        need("checked".equals(ok.get("status")));need("yes".equals(ok.get("root")));
        need("yes".equals(ok.get("netAdmin")));need("not_available".equals(ok.get("activation")));
        need("unknown".equals(ok.get("ip6tables")));
        var none=RootPreflight.parse(start+"root=yes\ncap=0000000000000000\n"+end);
        need("no".equals(none.get("netAdmin")));
        need("denied".equals(RootPreflight.parse(start+"root=no\n"+end).get("status")));
        need("invalid".equals(RootPreflight.parse(start+"root=yes\n").get("status")));
        need("invalid".equals(RootPreflight.parse(start+"root=yes\nroot=no\n"+end).get("status")));
        need("invalid".equals(RootPreflight.parse(start+"root=yes\ncap=x\n"+end).get("status")));
        need("invalid".equals(RootPreflight.parse(start+"root=yes\ncredential=secret\n"+end).get("status")));
        need("unknown".equals(RootPreflight.unavailable("timeout").get("root")));
        System.out.println("Explicit root preflight: bounded/strict parser and activation gate passed");
    }
}

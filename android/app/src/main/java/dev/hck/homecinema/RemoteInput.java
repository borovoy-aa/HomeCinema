package dev.hck.homecinema;

import java.util.Locale;
import java.util.regex.Pattern;

/** Feature probe only, then one allow-listed input command (no replay/fallback after a key). */
final class RemoteInput {
    static boolean supports(int status,String help){
        // Older Android exposes the input service but not this shell subcommand.
        return status==0&&help!=null&&help.length()<=65536
            &&Pattern.compile("(?im)^\\s*keyevent(?:\\s|$)").matcher(help).find();
    }
    static String command(String legacy,boolean fast){
        if(legacy==null||!legacy.matches("input keyevent (3|4|19|20|21|22|23|24|25|85|164)"))
            throw new IllegalArgumentException("Кнопка недоступна");
        return fast?"cmd "+legacy:legacy;
    }
    static boolean accepted(int status,String output){
        if(status!=0||output==null)return false;
        String v=output.toLowerCase(Locale.ROOT);
        return !v.contains("unknown command")&&!v.contains("exception")
            &&!v.contains("error:")&&!v.contains("not found")&&!v.contains("usage:")
            &&!v.contains("can't find service")&&!v.contains("cannot find service");
    }
}

package dev.hck.tv;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Page handles are distinct from gateway tokens and bound to the exact component. */
public final class SearchMoreWindowTest {
    static String token(char c){return String.valueOf(c).repeat(32);}
    public static void main(String[] args){
        AtomicLong time=new AtomicLong();
        SearchMoreWindow page=new SearchMoreWindow(time::get);
        String group=token('a'),scope="one";
        SearchMoreWindow.Slot a=page.begin(group,scope),b=page.begin(group,scope);
        assert a!=null&&b!=null&&page.begin(group,scope)==null;
        String raw=token('b'),one=page.offer(a,scope,raw),two=page.offer(b,scope,token('c'));
        assert SearchMoreWindow.validToken(one)&&SearchMoreWindow.validToken(two)&&!one.equals(raw)&&!one.equals(two);
        assert page.take(group,scope,raw)==null;
        assert page.take(token('d'),scope,one)==null;
        SearchMoreWindow.Claim claim=page.take(group,scope,one);
        assert claim!=null&&claim.slot==a&&claim.remote.equals(raw);
        assert page.take(group,scope,one)==null;
        String next=page.offer(a,scope,token('e'));assert !next.isEmpty()&&!next.equals(one);
        assert page.take(group,scope,one)==null;
        page.cancel(token('d'));assert page.current(a,scope)&&page.current(b,scope);
        SearchMoreWindow.Slot replacement=page.begin(token('f'),scope);
        assert replacement!=null&&!page.current(a,scope)&&!page.current(b,scope);
        assert page.offer(a,scope,raw).isEmpty()&&page.take(group,scope,two)==null;
        String live=page.offer(replacement,scope,raw);
        assert page.take(token('f'),"different",live)==null&&!page.current(replacement,scope);
        SearchMoreWindow.Slot later=page.begin(group,scope);
        String expires=page.offer(later,scope,raw);
        time.set(TimeUnit.SECONDS.toNanos(60));
        assert page.take(group,scope,expires)==null&&!page.current(later,scope);
        SearchMoreWindow.Slot pause=page.begin(group,scope);
        String paused=page.offer(pause,scope,raw);
        page.clear();assert page.take(group,scope,paused)==null&&!page.current(pause,scope);
        System.out.println("TV continuation handles: two slots, no raw token, one-shot, new group, scope, expiration and pause");
    }
}

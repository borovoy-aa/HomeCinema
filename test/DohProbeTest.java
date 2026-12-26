package dev.hck.homecinema;

import java.util.*;
public final class DohProbeTest {
    static byte[] response(byte[] q,int flags,int count,byte[] extra){
        byte[] r=Arrays.copyOf(q,q.length+extra.length);
        r[2]=(byte)(flags>>8);r[3]=(byte)flags;r[6]=(byte)(count>>8);r[7]=(byte)count;
        System.arraycopy(extra,0,r,q.length,extra.length);return r;
    }
    public static void main(String[] args){
        assert DohProbe.provider(1)==1&&DohProbe.provider(2)==2&&DohProbe.provider(3)==0&&DohProbe.provider("1")==0;
        assert DohProbe.endpoint(1).equals("https://cloudflare-dns.com/dns-query");
        assert DohProbe.endpoint(2).equals("https://dns.google/dns-query");
        byte[] q=DohProbe.query();
        assert q.length>=20&&q[2]==1&&q[5]==1&&q[q.length-3]==1;
        byte[] answer={(byte)0xc0,12,0,1,0,1,0,0,0,60,0,4,(byte)192,0,2,1};
        byte[] valid=response(q,0x8180,1,answer);
        assert DohProbe.parse(valid).kind==DohProbe.ANSWER;
        DohProbe.Result nxdomain=DohProbe.parse(response(q,0x8183,0,new byte[0]));
        assert nxdomain.kind==DohProbe.NO_ANSWER&&nxdomain.detail==3;
        assert DohProbe.parse(response(q,0x8180,0,new byte[0])).kind==DohProbe.NO_ANSWER;
        assert DohProbe.parse(Arrays.copyOf(valid,valid.length-1)).kind==DohProbe.MALFORMED;
        assert DohProbe.parse(response(q,0x8380,1,answer)).kind==DohProbe.MALFORMED;
        byte[] wrong=valid.clone();wrong[13]='x';assert DohProbe.parse(wrong).kind==DohProbe.MALFORMED;
        byte[] loop=valid.clone();loop[q.length+1]=(byte)q.length;assert DohProbe.parse(loop).kind==DohProbe.MALFORMED;
        assert !DohProbe.parse(valid).description().contains("192.0.2.1");
        byte[] target=DohProbe.query("authorized.example.org");
        DohProbe.Result scoped=DohProbe.parse(response(target,0x8180,1,answer),"authorized.example.org");
        assert scoped.kind==DohProbe.ANSWER&&scoped.addresses.size()==1;
        assert scoped.addresses.get(0).getHostAddress().equals("192.0.2.1");
        assert DohProbe.parse(response(target,0x8180,1,answer),"other.example.org").kind==DohProbe.MALFORMED;
        // CNAME to alias.example.org followed by A, even if unrelated A precedes it.
        byte[] cname={(byte)0xc0,12,0,5,0,1,0,0,0,60,0,19,5,'a','l','i','a','s',7,'e','x','a','m','p','l','e',3,'o','r','g',0};
        byte[] aliasA={5,'a','l','i','a','s',7,'e','x','a','m','p','l','e',3,'o','r','g',0,0,1,0,1,0,0,0,60,0,4,11,(byte)255,(byte)255,(byte)254};
        byte[] chain=new byte[cname.length+aliasA.length];System.arraycopy(cname,0,chain,0,cname.length);System.arraycopy(aliasA,0,chain,cname.length,aliasA.length);
        assert DohProbe.parse(response(target,0x8180,2,chain),"authorized.example.org").addresses.get(0).getHostAddress().equals("11.255.255.254");
        assert DohProbe.parse(response(target,0x8180,1,aliasA),"authorized.example.org").kind==DohProbe.NO_ANSWER;
        byte[] loopAlias={(byte)0xc0,12,0,5,0,1,0,0,0,60,0,2,(byte)0xc0,12};
        assert DohProbe.parse(response(target,0x8180,1,loopAlias),"authorized.example.org").kind==DohProbe.MALFORMED;
        System.out.println("DoH neutral A wire test: fixed HTTPS providers, exact name, validated CNAME chain, unrelated A rejected, NXDOMAIN, malformed/truncated/pointer loop");
    }
}

package dev.hck.homecinema;

/** Local routing hints, not evidence of the reverse TCP/TLS connection. */
final class RouteAssessment {
    private static long ipv4(String s){
        if(s==null)return -1;
        String[] parts=s.split("[.]",-1);if(parts.length!=4)return -1;
        long n=0;
        for(String p:parts){
            if(!p.matches("[0-9]{1,3}"))return -1;
            int x=Integer.parseInt(p);if(x>255)return -1;n=(n<<8)|x;
        }
        return n;
    }
    static String hint(String gateway,int prefix,String tv,String localRoute){
        long a=ipv4(gateway),b=ipv4(tv),route=ipv4(localRoute);
        if(a<0||b<0)return "unknown";
        if(route>0&&route!=a)return "different_interface";
        if(prefix<0||prefix>32)return "unknown";
        long mask=prefix==0?0:(0xffffffffL<<(32-prefix))&0xffffffffL;
        return (a&mask)==(b&mask)?"same_prefix":"different_prefix";
    }
}

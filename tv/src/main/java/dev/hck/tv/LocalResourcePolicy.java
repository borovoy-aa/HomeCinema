package dev.hck.tv;

import java.util.Map;

/** Restrict embedded profile/scripts on modern WebView, preserving legacy local
 * loads with no fetch metadata. CORP is also emitted by the response. */
final class LocalResourcePolicy {
    private static final String ORIGIN="http://localhost";
    static boolean localIndex(String value){
        if(value==null)return false;
        try{
            java.net.URI uri=new java.net.URI(value);
            return "http".equals(uri.getScheme())&&"localhost".equals(uri.getHost())&&uri.getPort()==-1
                &&"/index.html".equals(uri.getRawPath())&&uri.getRawUserInfo()==null;
        }catch(java.net.URISyntaxException e){return false;}
    }
    static boolean allowed(Map<String,String> headers){
        for(Map.Entry<String,String> entry:headers.entrySet()){
            String name=entry.getKey(), value=entry.getValue();
            if("Origin".equalsIgnoreCase(name)&&!ORIGIN.equals(value))return false;
            if("Sec-Fetch-Site".equalsIgnoreCase(name)&&
                !"same-origin".equalsIgnoreCase(value)&&!"none".equalsIgnoreCase(value))return false;
            if("Referer".equalsIgnoreCase(name)&&!ORIGIN.equals(value)&&
                (value==null||!value.startsWith(ORIGIN+"/")))return false;
        }
        return true;
    }
}

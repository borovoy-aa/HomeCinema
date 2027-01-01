package dev.hck.tv;
import java.util.*;
public class TVReason{
 public static void main(String[] args){
  for(String code:List.of("identity_conflict","transport","malformed","timeout")){
   int[] c=new int[12];
   c[8]=Arrays.asList(Link.FAILURE_STAGES).indexOf("link");
   c[9]=Arrays.asList(Link.FAILURE_REASONS).indexOf(code);
   String s=new Link.SearchReply("[]",c).failureNotice();
   assert !s.isBlank()&&!s.contains("не подтверждена");
   System.out.println(code+" "+s);
  }
 }
}

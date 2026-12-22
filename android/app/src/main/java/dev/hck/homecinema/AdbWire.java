package dev.hck.homecinema;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.function.IntConsumer;

/** Read protocol framing instead of waiting for an ADB stream to reach EOF. */
final class AdbWire {
    static final class Reply {
        final String text;
        final int status;
        Reply(String text,int status){this.text=text;this.status=status;}
    }
    static String command(String command,String marker){
        return command+"; hc_status=$?; printf '\\n"+marker+":%s\\n' \"$hc_status\"";
    }
    static Reply shell(InputStream input,String marker,int limit) throws IOException {
        ByteArrayOutputStream text=new ByteArrayOutputStream(),line=new ByteArrayOutputStream();
        byte[] chunk=new byte[4096];
        int total=0,n;
        while((n=input.read(chunk))!=-1){
            for(int i=0;i<n;i++){
                if(++total>limit)throw new IOException("Слишком большой ответ ADB");
                if(chunk[i]!='\n'){line.write(chunk[i]);continue;}
                String value=line.toString("UTF-8");
                if(value.endsWith("\r"))value=value.substring(0,value.length()-1);
                if(value.startsWith(marker+":")){
                    String code=value.substring(marker.length()+1);
                    if(!code.matches("[0-9]{1,3}")||Integer.parseInt(code)>255)
                        throw new IOException("Некорректный ответ ADB");
                    return new Reply(text.toString("UTF-8"),Integer.parseInt(code));
                }
                line.writeTo(text);text.write('\n');line.reset();
            }
        }
        throw new IOException("ADB закрыл поток без результата команды");
    }
    interface Writer {void write(byte[] data,int offset,int size)throws IOException;}
    private static void header(byte[] frame,String tag,int value){
        for(int i=0;i<4;i++){frame[i]=(byte)tag.charAt(i);frame[i+4]=(byte)(value>>>(8*i));}
    }
    private static void readExact(InputStream in,byte[] buf)throws IOException{
        int pos=0;while(pos<buf.length){int n=in.read(buf,pos,buf.length-pos);
            if(n<0)throw new EOFException("Неполный ответ ADB");if(n>0)pos+=n;}
    }
    static void push(InputStream apk,long size,InputStream reply,int maxData,String path,Writer writer,IntConsumer progress)throws IOException{
        byte[] name=(path+",33188").getBytes(StandardCharsets.UTF_8);
        if(size<=0||maxData<name.length+8)throw new IOException("Недопустимый размер пакета ADB");
        byte[] frame=new byte[8+name.length];header(frame,"SEND",name.length);
        System.arraycopy(name,0,frame,8,name.length);writer.write(frame,0,frame.length);
        frame=new byte[Math.min(32768+8,maxData)];
        long sent=0;int last=-5,n;
        while((n=apk.read(frame,8,frame.length-8))!=-1){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Передача отменена");
            if(n==0)continue;
            sent+=n;if(sent>size)throw new IOException("Размер APK изменился");
            header(frame,"DATA",n);writer.write(frame,0,n+8);
            int pct=(int)(sent*100/size);
            if(pct>=last+5||pct==100){progress.accept(pct);last=pct;}
        }
        if(sent!=size)throw new IOException("Неполный APK");
        frame=new byte[8];header(frame,"DONE",(int)(System.currentTimeMillis()/1000));
        writer.write(frame,0,8);
        readExact(reply,frame);
        if(!"OKAY".equals(new String(frame,0,4,StandardCharsets.US_ASCII))
                ||frame[4]!=0||frame[5]!=0||frame[6]!=0||frame[7]!=0)
            throw new IOException("Телевизор отклонил передачу APK");
    }
}

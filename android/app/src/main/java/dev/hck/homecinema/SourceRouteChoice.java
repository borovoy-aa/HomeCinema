package dev.hck.homecinema;

import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** One bounded, explicit connection check before an authorized source addition.
 * A successful TLS handshake is not a successful indexer result. */
final class SourceRouteChoice {
    enum State { OK, DNS, TCP, TLS_TRANSPORT, CERTIFICATE, UNKNOWN, CHANGED, TIMEOUT }
    interface Transport {State check(int profile,long remainingMs);}
    static final class Result {
        final State state;
        final int profile; // -1 direct, 0..4 native, 6/7 scoped DoH, -2 unconfirmed
        Result(State state,int profile){this.state=state;this.profile=profile;}
        boolean ready(){return state==State.OK;}
        boolean canCheckDeclaredAlternate(){return state==State.DNS||state==State.TCP||state==State.TLS_TRANSPORT;}
        String message(){
            switch(state){
                case OK:return "Защищённое соединение подтверждено. Проверяем сам источник.";
                case DNS:return "Не удалось определить пригодный адрес источника. Проверьте сеть и DNS.";
                case TCP:return "Не удалось соединиться с адресом источника. Проверьте подключение.";
                case CERTIFICATE:return "Не удалось подтвердить сертификат источника. Проверка остановлена.";
                case CHANGED:return "Сеть изменилась или проверка остановлена. Повторите вручную.";
                case TIMEOUT:return "Проверка не завершилась вовремя. Попробуйте позже.";
                case TLS_TRANSPORT:return "Ни один проверенный вариант не подтвердил защищённое соединение.";
                default:return "Причина ошибки соединения не подтверждена. Откройте настройки источника.";
            }
        }
    }
    static Result select(Transport transport,BooleanSupplier current,LongSupplier clock,long budgetMs){
        long deadline=clock.getAsLong()+budgetMs;
        int[] order={-1,0,3,2,4,1};
        boolean dns=false;
        for(int i=0;i<order.length;i++){
            int profile=order[i];
            if(!current.getAsBoolean())return new Result(State.CHANGED,-2);
            long remaining=deadline-clock.getAsLong();
            if(remaining<=0)return new Result(State.TIMEOUT,-2);
            State outcome=transport.check(profile,remaining);
            if(!current.getAsBoolean())return new Result(State.CHANGED,-2);
            if(clock.getAsLong()>=deadline)return new Result(State.TIMEOUT,-2);
            if(outcome==State.OK)return new Result(outcome,profile);
            if(i==0&&outcome==State.DNS){
                // Only explicit guided actions use this selector. Try fixed
                // DNS providers on confirmed resolution failure. Never combine
                // DNS and native TLS profiles without pinned-address evidence.
                dns=true;order=new int[]{-1,EmbeddedByeDpi.DOH_CLOUD,EmbeddedByeDpi.DOH_GOOGLE};
                continue;
            }
            if(dns){if(outcome==State.DNS)continue;return new Result(outcome,-2);}
            // Only a confirmed TLS transport interruption is a reason to try
            // another way of establishing TLS. Never retry certificate failures,
            // unclassified, TCP, access-denial or rate-limit outcomes.
            if(outcome!=State.TLS_TRANSPORT)return new Result(outcome,-2);
        }
        return new Result(dns?State.DNS:State.TLS_TRANSPORT,-2);
    }
}

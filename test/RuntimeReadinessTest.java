package dev.hck.homecinema;

import java.util.Map;

/** Supervisor states, not blanket network/ISP failures. No Android or external network. */
public final class RuntimeReadinessTest {
    private static void state(Map<String,Object> row,String expected){
        assert RuntimeReadiness.status(row).equals(expected):row;
        assert row.get("detail") instanceof String&&!((String)row.get("detail")).isEmpty();
    }
    public static void main(String[] args){
        state(RuntimeReadiness.hub(false,false,false,false,"Выключен"),"stopped");
        state(RuntimeReadiness.hub(true,false,false,false,"Выключен"),"stopped");
        state(RuntimeReadiness.hub(true,true,false,false,"Запуск"),"starting");
        state(RuntimeReadiness.hub(true,true,true,false,"Ожидаем домашнюю сеть"),"wait_network");
        state(RuntimeReadiness.hub(true,true,true,true,"Работает"),"ready");
        state(RuntimeReadiness.hub(true,true,true,false,"HTTPS: лимит повторов"),"error");
        state(RuntimeReadiness.guest(false,false,false),"missing");
        state(RuntimeReadiness.guest(false,false,true),"preparing");
        state(RuntimeReadiness.guest(true,false,false),"unverified");
        state(RuntimeReadiness.guest(true,true,false),"ready");
        state(RuntimeReadiness.guest(false,true,false),"missing");
        state(RuntimeReadiness.parser(false,false,true,false,false,false,false,false,"Выключен"),"stopped");
        state(RuntimeReadiness.parser(true,false,true,false,false,false,false,false,"Выключен"),"starting");
        state(RuntimeReadiness.parser(true,true,false,false,false,false,false,false,"Выключен"),"disabled");
        state(RuntimeReadiness.parser(true,true,true,true,false,false,true,false,"Выключен"),"wait_network");
        state(RuntimeReadiness.parser(true,true,true,false,false,false,true,true,"Выключен"),"deferred");
        state(RuntimeReadiness.parser(true,true,true,false,false,true,true,false,"Распаковка Alpine"),"starting");
        state(RuntimeReadiness.parser(true,true,true,false,false,false,false,false,"Linux не запустился"),"error");
        state(RuntimeReadiness.parser(true,true,true,false,true,true,false,false,"API отвечает"),"ready");
        state(RuntimeReadiness.torrent(false,false,false,false,false,false,"Выключен"),"stopped");
        state(RuntimeReadiness.torrent(true,false,false,false,false,false,"Выключен"),"starting");
        state(RuntimeReadiness.torrent(true,true,true,false,false,false,"Выключен"),"wait_network");
        state(RuntimeReadiness.torrent(true,true,false,false,false,true,"Выключен"),"deferred");
        state(RuntimeReadiness.torrent(true,true,false,false,true,false,"Процесс работает"),"starting");
        state(RuntimeReadiness.torrent(true,true,false,false,false,false,"Процесс запущен"),"error");
        state(RuntimeReadiness.torrent(true,true,false,true,true,false,"Работает"),"ready");
        state(RuntimeReadiness.online(false,false,true,false,false,false,false,"Выключен"),"stopped");
        state(RuntimeReadiness.online(true,true,false,false,false,false,false,"Выключен"),"disabled");
        state(RuntimeReadiness.online(true,true,true,true,false,false,false,""),"wait_network");
        state(RuntimeReadiness.online(true,true,true,false,false,true,false,""),"starting");
        state(RuntimeReadiness.online(true,true,true,false,false,false,true,""),"deferred");
        state(RuntimeReadiness.online(true,true,true,false,false,false,false,"Lampac: ошибка"),"error");
        Map<String,Object> localOnline=RuntimeReadiness.online(true,true,true,false,true,false,false,"Lampac запущен");
        state(localOnline,"ready");
        assert ((String)localOnline.get("detail")).contains("запуск видео не проверены");
        state(RuntimeReadiness.tv(0,0),"unverified");
        state(RuntimeReadiness.tv(0,2),"unverified");
        state(RuntimeReadiness.tv(1,2),"partial");
        state(RuntimeReadiness.tv(2,2),"recent");
        assert RuntimeReadiness.tv(7,2).get("recent").equals(2);
        assert RuntimeReadiness.torrentReason(RuntimeReadiness.torrent(false,false,false,false,false,false,"Выключен")).equals("server_stopped");
        assert RuntimeReadiness.torrentReason(RuntimeReadiness.torrent(true,true,false,false,true,false,"Процесс работает")).equals("server_starting");
        assert RuntimeReadiness.torrentReason(RuntimeReadiness.torrent(true,true,false,true,true,false,"Работает")).isEmpty();
        System.out.println("Runtime readiness: service off, pending, no network, guest missing/preparing/unverified/ready, disabled parser, real API state and health guard distinguished");
    }
}

package dev.hck.homecinema;
import static dev.hck.homecinema.ServerNotice.State.*;

public final class ServerNoticeTest {
    public static void main(String[] args){
        ServerNotice boot=ServerNotice.startup();
        assert boot.title.equals("Станция запускается")&&boot.rows.size()==2;
        assert !boot.collapsed.contains("готов");
        assert ServerNotice.gateway(false,"Ожидаем домашнюю сеть")==WAIT_NETWORK;
        assert ServerNotice.gateway(false,"Подключаемся к домашней сети")==STARTING;
        assert ServerNotice.gateway(true,"Ошибка проверки сервера")==FAILED;
        assert ServerNotice.gateway(false,"raw http://example.invalid secret")==UNKNOWN;
        assert ServerNotice.torrent(false,true,true,false,"Работает")==WAIT_NETWORK;
        assert ServerNotice.torrent(true,true,true,false,"API отвечает")==READY;
        assert ServerNotice.torrent(true,false,true,false,"Процесс работает · ожидаем API")==STARTING;
        assert ServerNotice.torrent(true,false,false,true,"Запуск отложен · Health Guard")==DEFERRED;
        assert ServerNotice.torrent(true,false,false,false,"Ошибка запуска или занят порт 18090")==FAILED;
        assert ServerNotice.parser(false,true,false,-1,false,false,false,"Ошибка запуска")==OFF;
        assert ServerNotice.parser(true,true,true,0,true,false,false,"API отвечает")==NO_SOURCES;
        assert ServerNotice.parser(true,true,true,-1,true,false,false,"API отвечает")==SOURCES_UNKNOWN;
        assert ServerNotice.parser(true,true,false,-1,true,false,false,"API временно не отвечает")==FAILED;
        assert ServerNotice.parser(true,true,false,-1,false,true,true,"Выключен")==DEFERRED;
        assert ServerNotice.parser(true,true,false,-1,false,false,false,"Выключен")==UNKNOWN;
        assert ServerNotice.online(false,true,false,false,false,"Lampac остановился")==OFF;
        assert ServerNotice.online(true,true,true,true,false,"Lampac запущен")==READY;
        assert ServerNotice.online(true,false,true,true,false,"Lampac запущен")==WAIT_NETWORK;
        assert ServerNotice.online(true,true,false,true,false,"Lampac: API временно недоступны")==FAILED;
        assert ServerNotice.online(true,true,false,true,false,"Запускаем Lampac")==STARTING;
        assert ServerNotice.online(true,true,false,false,false,"Выключен")==UNKNOWN;
        assert ServerNotice.panel(false,true,false,"Не удалось открыть порт")==OFF;
        assert ServerNotice.panel(true,true,false,"Готовим отдельный HTTPS")==STARTING;
        assert ServerNotice.panel(true,true,false,"Не удалось открыть порт HTTPS панели")==FAILED;
        assert ServerNotice.panel(true,true,true,"")==READY;

        ServerNotice partial=ServerNotice.project(READY,READY,STARTING,-1,OFF,READY,1,2,false);
        assert partial.title.equals("Модули запускаются");
        assert partial.collapsed.equals("ТВ недавно: 1/2 · модули 2/3");
        assert partial.rows.size()==5;
        assert partial.rows.get(1).equals("Торренты: API готов");
        assert partial.rows.get(3).equals("Онлайн: выключен");
        assert partial.rows.get(4).equals("Веб-панель: HTTPS готов");
        ServerNotice ready=ServerNotice.project(READY,READY,READY,3,OFF,OFF,0,0,false);
        assert ready.title.equals("Станция доступна")&&ready.collapsed.equals("Нет привязанных ТВ · модули 2/2");
        assert ready.rows.get(2).equals("Поиск: API готов · источников 3");
        ServerNotice noSources=ServerNotice.project(READY,READY,NO_SOURCES,0,OFF,OFF,1,1,false);
        assert noSources.title.equals("Поиск без источников")&&noSources.rows.get(2).contains("нет включённых источников");
        assert noSources.collapsed.contains("Выбрать источники поиска");
        ServerNotice unknown=ServerNotice.project(READY,READY,SOURCES_UNKNOWN,-1,OFF,OFF,1,1,false);
        assert unknown.title.equals("Источники не проверены")&&!unknown.rows.get(2).contains("готов");
        assert ServerNotice.project(WAIT_NETWORK,WAIT_NETWORK,NO_SOURCES,0,OFF,OFF,1,1,false).title.equals("Ожидаем домашнюю сеть");
        ServerNotice failure=ServerNotice.project(FAILED,UNKNOWN,OFF,0,FAILED,OFF,8,2,false);
        assert failure.title.equals("Нужна проверка связи")&&failure.collapsed.contains("2/2");
        assert failure.rows.get(1).contains("не подтверждено");
        ServerNotice offline=ServerNotice.project(WAIT_NETWORK,WAIT_NETWORK,OFF,-1,WAIT_NETWORK,OFF,0,1,false);
        assert offline.title.equals("Ожидаем домашнюю сеть")&&!offline.rows.toString().contains("API готов");
        ServerNotice guarded=ServerNotice.project(READY,DEFERRED,OFF,-1,OFF,OFF,0,1,true);
        assert guarded.title.equals("Запуски приостановлены")&&guarded.footer.contains("отложены");
        ServerNotice chosen=ServerNotice.project(READY,READY,READY,3,OFF,OFF,1,1,false)
            .withSelected("TCL\nгостиная",100,null,true);
        assert chosen.collapsed.equals("TCL гостиная на связи · поиск на паузе")&&chosen.route.equals("sources");
        ServerNotice stale=ready.withSelected("TCL",151000,"21:15",false);
        assert stale.collapsed.contains("ответ в 21:15")&&stale.route.equals("televisions");
        assert noSources.route.equals("sources")&&offline.route.equals("station");
        assert !chosen.signature("").equals(stale.signature(""));
        String signature=failure.signature("");
        assert !signature.contains("example.invalid")&&!signature.contains("18090")&&!signature.contains("Lampac");
        assert signature.equals(failure.signature(""))&&!signature.equals(failure.signature("CPU NODE01: 1%"));
        System.out.println("Server notice: startup, partial/off/error/unknown states, recent TV counts, source readiness, guard, no raw details, update signature");
    }
}

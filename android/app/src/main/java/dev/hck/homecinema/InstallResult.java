package dev.hck.homecinema;

/** Fixed, non-sensitive installer messages. Never include remote response bodies or secrets. */
final class InstallResult {
    static String message(int exit){
        switch(exit){
            case 12:return "Prowlarr: несовместимая архитектура";
            case 13:return "Prowlarr: ошибка замены файлов";
            case 21:return "Prowlarr: не удалось установить библиотеки Alpine";
            case 22:return "Prowlarr: загрузка не удалась. Проверьте интернет";
            case 23:return "Prowlarr: неверная контрольная сумма. Архив отклонён";
            case 24:return "Prowlarr: ошибка распаковки. Проверьте свободное место";
            case 25:return "Prowlarr: неподходящая структура архива";
            default:return "Установка Prowlarr не завершена. Проверьте сеть и место";
        }
    }
}

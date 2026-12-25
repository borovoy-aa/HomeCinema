// Explicit IDs must match EmbeddedByeDpi.MAX_PROFILE and pinned native argv.
const byeDpiProfiles=<int,String>{
  0:'Контроль · без изменений',
  1:'TCP · начало TLS',
  2:'TCP · середина SNI',
  3:'TLS · отдельные записи',
  4:'TCP + TLS · комбинированный',
};
String byeDpiProfileName(int id)=>byeDpiProfiles[id]??'Неизвестный профиль';
String byeDpiProfileDetail(int id)=>switch(id){
  0=>'Проверяет локальный прокси без воздействия на исходящий поток.',
  1=>'Разделяет начало TLS-запроса на части.',
  2=>'Разделяет поток в середине имени TLS-сервера (SNI).',
  3=>'Создаёт несколько TLS-записей без изменения содержимого запроса.',
  4=>'Сочетает разделение TLS-записей и начала TCP-потока.',
  _=>'Профиль не подтверждён.',
};

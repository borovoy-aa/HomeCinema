import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/torrent_cinema.dart';

void main() {
  for (final scenario in ['direct','group','combined']) {
    testWidgets('manual repeat after a 120s local wait - $scenario', (t) async {
      const native=MethodChannel('audit525');
      int searches=0;
      t.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
        if(call.method!='torrentOwnerSearch')return true;
        searches++;
        if(searches>1) return {'status':'local_rate_limit','retryAfterSeconds':120};
        return {'status':'partial','groupsPartial':scenario!='direct',
          if(scenario!='group') ...{'resolverStatus':'local_rate_limit','resolverRetrySeconds':120},
          'groups':2,'responded':scenario=='direct'?2:1,'input':2,
          'retryAfterSeconds':120,
          if(scenario!='direct') 'groupDetail':'Локальный API Prowlarr (429) · повтор не ранее чем через 120 с',
          'searchId':'fixture','items':[{'id':'one','title':'Available fixture','source':'Local'}]};
      });
      addTearDown(()=>t.binding.defaultBinaryMessenger.setMockMethodCallHandler(native,null));
      await t.pumpWidget(const MaterialApp(home:TorrentCinemaScreen(native:native,tvId:'tv',tvName:'TV')));
      await t.enterText(find.byType(TextField),'sample');await t.pumpAndSettle();
      await t.tap(find.text('Найти'));await t.pumpAndSettle();
      expect(find.text('Available fixture'),findsOneWidget);
      expect(find.textContaining('120 с'),findsOneWidget);
      await t.tap(find.text('Найти'));await t.pumpAndSettle();
      final kept=find.text('Available fixture').evaluate().isNotEmpty;
      print('AUDIT scenario=$scenario calls=$searches retained=$kept');
      expect(searches,1,reason:'explicit repeat while Retry-After is active');
      expect(kept,isTrue);
    });
  }
}

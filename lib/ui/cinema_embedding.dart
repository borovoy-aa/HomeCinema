import 'package:material_ui/material_ui.dart';

enum CinemaMode { online, torrent }

/// Presentation only. The existing screen State continues to own the native
/// client, session, candidate lease, confirmation and playback lifecycle.
class CinemaEmbedding {
  const CinemaEmbedding({required this.query,required this.year,required this.focus,
    required this.modes,required this.footer,required this.authorize,required this.current,
    this.gate,this.onAlternative,this.onCheckServer});
  final TextEditingController query,year;
  final FocusNode focus;
  final List<Widget> modes,footer;
  final Future<bool> Function() authorize;
  final bool Function() current;
  final CinemaGate? gate;
  final VoidCallback? onAlternative,onCheckServer;
}

class CinemaGate {
  const CinemaGate(this.title,this.detail,this.label,this.icon,this.action);
  final String title,detail,label;
  final IconData icon;
  final VoidCallback? action;

  List<Widget> body()=>[
    Semantics(liveRegion:true,child:Text(title,style:const TextStyle(fontWeight:FontWeight.w700,fontSize:20))),
    if(detail.isNotEmpty)Padding(padding:const EdgeInsets.only(top:6,bottom:10),child:Text(detail)),
    cinemaPrimary(label,icon,action),
  ];
}

Widget cinemaTitle()=>const Text('Кино',style:TextStyle(fontSize:31,fontWeight:FontWeight.w700,letterSpacing:-.8));
Widget cinemaQueryField(TextEditingController query, FocusNode focus,{bool enabled=true,
  ValueChanged<String>? onChanged,ValueChanged<String>? onSubmitted})=>TextField(
    key:const ValueKey('cinema-query'),controller:query,focusNode:focus,maxLength:120,
    enabled:enabled,textInputAction:TextInputAction.search,onChanged:onChanged,onSubmitted:onSubmitted,
    decoration:const InputDecoration(labelText:'Фильм или сериал',prefixIcon:Icon(Icons.search),counterText:''));
Widget cinemaPrimary(String label,IconData icon,VoidCallback? action)=>FilledButton.icon(
  key:const ValueKey('cinema-primary-action'),onPressed:action,icon:Icon(icon),label:Text(label,textAlign:TextAlign.center));

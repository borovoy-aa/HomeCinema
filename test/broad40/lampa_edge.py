"""Run from repo root. Reuse its synthetic local source and examine only first continuation."""
from pathlib import Path
src=Path('test/search_more_browser.py').read_text()
a=src.index('                print("Actual pinned Lampa component')
b=src.index('            except Exception:',a)
src=src[:a]+'''                print("merge1",page.evaluate("window.before"),"merge2",page.evaluate("window.after"),flush=True)
                def label():return page.locator(".activity--active .node01-more").inner_text().strip()
                print("completed",label(),flush=True)
                page.wait_for_timeout(46500)
                print("after46.5",label(),calls,flush=True)
'''+src[b:]
src=src.replace('rows=[] if query==','rows=[] if query==').replace('else [row(1)]\n','else [dict(row(1),downloadUrl=row(1)["downloadUrl"]+"&tr=https%3A%2F%2Ffixture.invalid%2Fa")]\n')
src=src.replace('rows=[row(1),row(2)]','rows=[dict(row(1),seeders=25),row(2)]')
src=src.replace("            Lampa.Activity.push({url:'',title:'Fixture search'", """            const create=Node01SearchMore.create;
            Node01SearchMore.create=function(){const s=create();const next=s.next;
              s.next=function(current,done){
                window.before=current.map(x=>[x.Seeders,x.MagnetUri.includes('&tr=')]);
                return next(current,rows=>{window.after=rows.map(x=>[x.Seeders,x.MagnetUri.includes('&tr=')]);done(rows);});};
              return s;};
            Lampa.Activity.push({url:'',title:'Fixture search'""")
exec(compile(src,"local_component_test","exec"))

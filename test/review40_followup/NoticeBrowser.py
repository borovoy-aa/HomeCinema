from pathlib import Path
import json
s=Path('test/search_more_browser.py').read_text()
s=s[:s.index('            try:\n                page.wait_for_selector')]+'''            page.wait_for_timeout(2700)
            label=page.locator(".activity--active").inner_text()
            assert calls["search"]==1
            if mode=="issue" and page.locator(".activity--active .node01-back.selector:visible").count():
                page.locator(".activity--active .node01-back.selector:visible").evaluate("(el)=>$(el).trigger('hover:enter')")
                page.wait_for_selector(".activity--active .node01-back",state="hidden",timeout=5000)
            if mode=="more":
                assert page.locator(".activity--active .node01-more.selector:visible").count()==1
            print(json.dumps(dict(mode=mode,body=label,requests=calls),ensure_ascii=False),flush=True)
    finally:
        server.shutdown();thread.join(timeout=3)
'''
s=s.replace('dict(rows=rows,more=handle,answered=0,total=0)', 'dict(rows=rows if mode=="one" else [],more=handle if mode=="more" else "",answered=0,total=0,notice="" if mode=="zero" else "Не удалось подтвердить доступность найденных вариантов. Сервис временно недоступен. Отложено: 6.")')
s=s.replace('page.wait_for_timeout(5000)','page.wait_for_timeout(1600)')
for mode in ['zero','issue','more','one']:
    exec(compile(s,'fixture','exec'),dict(mode=mode))

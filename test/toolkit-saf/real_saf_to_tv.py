#!/usr/bin/env python3
"""Two disposable official Android emulators, isolated loopback, real DocumentsUI.
No product runtime patch, user device, external network route or release key."""
import hashlib,json,os,pathlib,re,subprocess,sys,tempfile,time,xml.etree.ElementTree as ET
PHONE='emulator-5554';TV='emulator-5556';APP='dev.hck.homecinema';TVAPP='dev.hck.tv';RUNNER='dev.hck.tv.test/dev.hck.tv.test.HubInstrumentation'
PORT='tcp:18761';SOURCE='/sdcard/Movies/NODE01Fixture/fixture.mp4'
OUT=pathlib.Path(sys.argv[1]);OUT.mkdir(parents=True,exist_ok=True)
def adb(serial,*args,timeout=30,input=None,binary=False):
    p=subprocess.run(['adb','-s',serial,*args],input=input,timeout=timeout,check=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT)
    return p.stdout if binary else p.stdout.decode(errors='replace').strip()
def wait(fn,label,seconds=120):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        try:
            result=fn()
            if result is not None and result is not False:return result
        except (subprocess.CalledProcessError,json.JSONDecodeError,ET.ParseError):pass
        time.sleep(.5)
    raise AssertionError(label)
def status():
    try:result=json.loads(adb(PHONE,'shell','run-as',APP,'cat','files/lab-status.json'))
    except (subprocess.CalledProcessError,json.JSONDecodeError):return {}
    if result.get('phase')=='failed':raise AssertionError(result)
    return result
def waitphase(phase,seconds=120):return wait(lambda:(p if (p:=status()).get('phase')==phase else None),phase,seconds)
def ui():
    adb(PHONE,'shell','uiautomator','dump','/sdcard/node01-lab-ui.xml',timeout=20)
    xml=adb(PHONE,'shell','cat','/sdcard/node01-lab-ui.xml')
    return ET.fromstring(xml)
def tap(node):
    a=list(map(int,re.findall(r'\d+',node.attrib['bounds'])))
    assert len(a)==4,node.attrib
    adb(PHONE,'shell','input','tap',str((a[0]+a[2])//2),str((a[1]+a[3])//2))
def find_use():
    root=ui()
    labels=[x.attrib.get('text','') for x in root.iter('node')]
    # Require the intended folder/file visible before selecting; never grant
    # a different tree. System picker locale is prepared as en-US by runner.
    if not any('NODE01Fixture' in x for x in labels) or not any('fixture.mp4' in x for x in labels):return None
    for n in root.iter('node'):
        if n.attrib.get('enabled')=='true' and (n.attrib.get('text','').upper()=='USE THIS FOLDER' or n.attrib.get('resource-id','').endswith(':id/action_menu_select')):return n
    return None
def approve_folder():
    use=wait(find_use,'DocumentsUI intended folder not selectable',45);tap(use)
    def confirm():
        root=ui();labels=[x.attrib.get('text','') for x in root.iter('node')]
        if not any('NODE01Fixture' in s for s in labels):return None
        return next((n for n in root.iter('node') if n.attrib.get('enabled')=='true' and n.attrib.get('text','').upper()=='ALLOW'),None)
    tap(wait(confirm,'explicit Android grant dialog for test folder',45))
def prefs(pin):
    xml=ET.Element('map');ET.SubElement(xml,'string',name='home').text=json.dumps({'host':'127.0.0.1','id':'a'*32,'key':'b'*64,'pin':pin},separators=(',',':'));ET.SubElement(xml,'string',name='profile').text='{"rev":12}'
    adb(TV,'shell','am','force-stop',TVAPP)
    adb(TV,'shell','-T',"run-as dev.hck.tv sh -c 'mkdir -p shared_prefs && cat > shared_prefs/hc.xml'",input=ET.tostring(xml,encoding='utf-8',xml_declaration=True))
def instrument(mode,marker,name):
    raw=adb(TV,'shell','am','instrument','-r','-w','-e','node01OfflineFileMode',mode,RUNNER,timeout=140)
    (OUT/(name+'.txt')).write_text(raw)
    assert 'INSTRUMENTATION_CODE: -1' in raw and marker in raw,raw
    return next(l for l in raw.splitlines() if marker in l)
def digest_file():return hashlib.sha256(adb(TV,'exec-out','run-as',TVAPP,'cat','files/tv-receipt/fixture.mp4',binary=True,timeout=40)).hexdigest()
def main():
    assert os.environ.get('NODE01_PR03_DISPOSABLE')=='1'
    assert {p.name for p in pathlib.Path('/sys/class/net').iterdir()}=={'lo'}
    devices=subprocess.check_output(['adb','devices'],text=True)
    assert {l.split()[0] for l in devices.splitlines()[1:] if l.strip()}=={PHONE,TV},devices
    for serial in (PHONE,TV):
        assert adb(serial,'shell','getprop','ro.kernel.qemu')=='1'
    assert not adb(TV,'shell','run-as',TVAPP,'sh','-c','"ls -A files/tv-receipt 2>/dev/null || true"')
    evidence={'result':'INCOMPLETE','candidate_sha':subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip(),'phases':{}}
    try:
        with tempfile.TemporaryDirectory(prefix='node01-pr03-saf-') as tmp:
            clip=pathlib.Path(tmp)/'fixture.mp4'
            cmd=['ffmpeg','-hide_banner','-loglevel','error','-nostdin','-y']
            for color in ('red','lime','blue','yellow'):cmd+=['-f','lavfi','-i',f'color=c={color}:s=1920x1080:r=15:d=10']
            cmd+=['-filter_complex','[0:v][1:v][2:v][3:v]concat=n=4:v=1:a=0[v]','-map','[v]','-an','-c:v','libx264','-preset','ultrafast','-pix_fmt','yuv420p','-b:v','1M','-minrate','1M','-maxrate','1M','-bufsize','2M','-x264-params','nal-hrd=cbr','-g','15','-threads','2','-movflags','+faststart',str(clip)]
            subprocess.run(cmd,check=True,timeout=120)
            expected=hashlib.sha256(clip.read_bytes()).hexdigest();evidence['fixture_sha256']=expected
            adb(PHONE,'shell','mkdir','-p','/sdcard/Movies/NODE01Fixture')
            adb(PHONE,'push',str(clip),SOURCE,timeout=45)
            adb(PHONE,'shell','am','start','-n',APP+'/.Pr03SafFixtureActivity')
            wait(lambda:status().get('phase')=='picker' and status().get('pickerPass')==0,'first picker',30)
            approve_folder()
            wait(lambda:status().get('phase')=='picker' and status().get('pickerPass')==1,'second picker after OS revoke',45)
            approve_folder()
            offer=waitphase('offer_ready',90)
            assert offer['sha256']==expected and offer['bytes']==clip.stat().st_size and offer['realGrantRevoke'] and offer['existingStream'],offer
            evidence['phone_offer']=offer
            # The real phone Hub.API and TV Link use the same local TLS port.
            # ADB only bridges two disposable guests over isolated host loopback.
            adb(PHONE,'forward',PORT,PORT);adb(TV,'reverse',PORT,PORT);prefs(offer['pin'])
            evidence['phases']['receive']=instrument('receive','TV_FILE_UI_RECEIVED','receive');assert digest_file()==expected
            waitphase('delete_ready',30)
            adb(PHONE,'shell','rm',SOURCE)
            adb(PHONE,'shell','run-as',APP,'touch','files/delete-go')
            done=waitphase('phone_done',30)
            assert done['actualTvVerified'] and done['sourceDeleteRevoked'] and done['folderForgetRevoked'];evidence['phone_done']=done
            adb(PHONE,'forward','--remove',PORT);adb(TV,'reverse','--remove',PORT)
            adb(PHONE,'shell','am','force-stop',APP);adb(PHONE,'emu','kill')
            # Actual TV private receipt is independent after source deletion,
            # grant revoke, complete phone VM shutdown and route removal.
            adb(TV,'shell','am','force-stop',TVAPP)
            evidence['phases']['offline_process_restart']=instrument('play','TV_FILE_OFFLINE_PLAY_PASS','offline_process_restart');assert digest_file()==expected
            old_boot=adb(TV,'shell','cat','/proc/sys/kernel/random/boot_id');adb(TV,'reboot',timeout=45)
            adb(TV,'wait-for-device',timeout=180)
            wait(lambda:adb(TV,'shell','getprop','sys.boot_completed')=='1' and adb(TV,'shell','cat','/proc/sys/kernel/random/boot_id')!=old_boot,'TV actual reboot',180)
            adb(TV,'shell','input','keyevent','82');assert digest_file()==expected
            evidence['phases']['offline_reboot']=instrument('play','TV_FILE_OFFLINE_PLAY_PASS','offline_reboot');assert digest_file()==expected
            evidence['result']='PASS';print(json.dumps(evidence,ensure_ascii=False))
    finally:
        for serial in (PHONE,TV):
            try:(OUT/(serial+'.logcat.txt')).write_text(adb(serial,'logcat','-d','-t','2000',timeout=20))
            except Exception:pass
        (OUT/'proof.json').write_text(json.dumps(evidence,indent=2,ensure_ascii=False))
        try:(OUT/'phone-picker.xml').write_text(ET.tostring(ui(),encoding='unicode'))
        except Exception:pass
if __name__=='__main__':main()

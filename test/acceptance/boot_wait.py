import subprocess,time
while subprocess.check_output(['adb','shell','getprop','sys.boot_completed'],timeout=10).strip()!=b'1':
    time.sleep(2)

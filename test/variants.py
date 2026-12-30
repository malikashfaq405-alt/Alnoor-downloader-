import re, shutil, subprocess
M='app/src/main/java/com/alnoor/downloader/'
def build(name, f=None, a=None, b=None):
    if f:
        s=open(f).read(); assert a in s, (name, a); open(f,'w').write(s.replace(a,b,1))
    subprocess.run('gradle --no-daemon -q -PtestAbi assembleRelease', shell=True, check=True)
    shutil.copy('app/build/outputs/apk/release/app-x86_64-release.apk','/tmp/%s.apk'%name)
    subprocess.run(['git','checkout','--',f or '.'])
build('new')
SHOW = 'show(state == null ? HOME : state.getInt("screen", HOME));'
build('noshow', M+'MainActivity.java', SHOW, '')
build('noframe', M+'MainActivity.java', 'frame();\n        ' + SHOW, 'content = new FrameLayout(this);\n        setContentView(content);')
build('norefresh', M+'MainActivity.java', 'handler.post(refresh);', '')
build('nohardware', 'app/src/main/AndroidManifest.xml', '<application', '<application android:hardwareAccelerated="false"')

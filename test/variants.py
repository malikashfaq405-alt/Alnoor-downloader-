import re, shutil, subprocess
M='app/src/main/java/com/alnoor/downloader/'
def build(name, f=None, a=None, b=None):
    if f:
        s=open(f).read(); assert a in s, (name, a); open(f,'w').write(s.replace(a,b,1))
    subprocess.run('gradle --no-daemon -q -PtestAbi assembleRelease', shell=True, check=True)
    shutil.copy('app/build/outputs/apk/release/app-x86_64-release.apk','/tmp/%s.apk'%name)
    if f: subprocess.run(['git','checkout','--',f])
build('new')
SHOW = 'show(state == null ? HOME : state.getInt("screen", HOME));'
build('noshow', M+'MainActivity.java', SHOW, '')
x=open(M+'MainActivity.java').read(); assert SHOW in x and 'frame();' in x
open(M+'MainActivity.java','w').write(x.replace(SHOW,'',1).replace('        frame();\n','        content = new FrameLayout(this);\n        setContentView(content);\n',1))
build('noframe')
subprocess.run(['git','checkout','--',M+'MainActivity.java'])
build('norefresh', M+'MainActivity.java', 'handler.post(refresh);', '')
build('nohardware', 'app/src/main/AndroidManifest.xml', '<application', '<application android:hardwareAccelerated="false"')

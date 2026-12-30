import re, shutil, subprocess
M='app/src/main/java/com/alnoor/downloader/'
def build(name, f=None, a=None, b=None):
    if f:
        s=open(f).read(); assert a in s, (name, a); open(f,'w').write(s.replace(a,b,1))
    subprocess.run('gradle --no-daemon -q -PtestAbi assembleRelease', shell=True, check=True)
    shutil.copy('app/build/outputs/apk/release/app-x86_64-release.apk','/tmp/%s.apk'%name)
    subprocess.run(['git','checkout','--',f or '.'])
build('new')
build('blank', M+'MainActivity.java', 'super.onCreate(state);', 'super.onCreate(state);\n        if (true) { setContentView(new View(this)); return; }')
build('blank-nosettheme', M+'MainActivity.java', 'Ui.theme(this);                 // before anything is drawn\n        super.onCreate(state);', 'super.onCreate(state);\n        if (true) { setContentView(new View(this)); return; }')
build('nosettheme', M+'Ui.java', 'c.setTheme(dark ? R.style.Dark : R.style.Light);', '')
build('nonav', M+'MainActivity.java', 'drawNav();\n        if (screen', 'if (screen')
build('noelevation', M+'MainActivity.java', 'nav.setElevation(dp(8));', '')

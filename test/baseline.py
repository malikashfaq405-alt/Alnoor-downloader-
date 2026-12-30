"""Prepares the version from before the speed work (branch phase2-baseline) to be measured like the new one:
a non-debuggable release build. usage: python3 test/baseline.py <its folder>"""
import sys
p = sys.argv[1] + '/app/build.gradle'
s = open(p).read()
a = '    signingConfigs {'
assert a in s
s = s.replace(a, '''    buildTypes { release { debuggable false; minifyEnabled false; signingConfig signingConfigs.debug } }
    testBuildType 'release'
    lint { checkReleaseBuilds false }
    signingConfigs {''', 1)
open(p, 'w').write(s)

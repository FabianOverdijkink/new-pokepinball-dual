"""New Poke Pinball for the RG DDS's two screens.
python build.py [release.apk]   without a file: the newest release from the maker's GitHub, checked
python build.py ... --all        for the emulator too, not the DDS alone
python build.py ... --install    and on the DDS (or the emulator) that adb sees
The game's own update button does the same by itself; this is for the first time, or if that ever fails."""
import glob, hashlib, json, os, shutil, subprocess, sys, urllib.request
HERE = os.path.dirname(os.path.abspath(__file__)); os.chdir(HERE)
SDK = os.path.expanduser('~/AppData/Local/Android/Sdk').replace('\\', '/')
BT, JAR = SDK + '/build-tools/36.0.0', SDK + '/platforms/android-36/android.jar'
CLANG = SDK + '/ndk/27.2.12479018/toolchains/llvm/prebuilt/windows-x86_64/bin/clang.exe'
SIG = BT + '/lib/apksigner.jar'
files = [a for a in sys.argv[1:] if not a.startswith('--')]
def run(*a): subprocess.run(a, check=True)
def newest():
    with urllib.request.urlopen('https://api.github.com/repos/ZallaxDev/new-pokepinball/releases/latest') as r: rel = json.load(r)
    url = {a['name']: a['browser_download_url'] for a in rel['assets']}
    f = 'release-%s.apk' % rel['tag_name']
    if not os.path.exists(f):
        print('downloading', rel['tag_name']); urllib.request.urlretrieve(url['new-pokepinball-android.apk'], f + '.part'); os.replace(f + '.part', f)
    with urllib.request.urlopen(url['SHA256SUMS']) as r: want = [l.split()[0] for l in r.read().decode().splitlines() if l.endswith('new-pokepinball-android.apk')][0]
    assert hashlib.sha256(open(f, 'rb').read()).hexdigest() == want, 'the download is damaged'
    return f
release = files[0] if files else newest()
shutil.rmtree('work', ignore_errors=True)
for d in ('cls', 'dex', 'parts'): os.makedirs('work/' + d)
# This app's own key, made once. Keep key/ and never share it: with another key Android refuses the new version
# over the old one, and removing that one loses the save.
have = [os.path.exists('key/' + f) for f in ('key.p8', 'cert.der')]
if any(have) and not all(have): sys.exit('key/ is not complete: put its files back')
if not any(have):
    import secrets, tempfile
    os.makedirs('key', exist_ok=True)
    with tempfile.TemporaryDirectory() as t:
        store, word = t + '/k.p12', secrets.token_hex(16)
        run('keytool', '-genkeypair', '-storetype', 'PKCS12', '-keystore', store, '-storepass', word, '-alias', 'dual', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '36500', '-dname', 'CN=New Poke Pinball two screens')
        run('java', 'tools/MakeKey.java', store, word, 'key')
if not os.path.exists('key/lineage.bin'): open('key/lineage.bin', 'wb').close()   # only for a key that follows an older one
if not os.path.exists('../npp'):       # the game's source, for its Java classes
    run('git', 'clone', '--depth', '1', '--branch', 'v1.0.0', 'https://github.com/ZallaxDev/new-pokepinball.git', '../npp')
java = [f for d in ('sdl/android-project/app/src/main/java', '../npp/android_port/app/src/main/java', 'src') for f in glob.glob(d + '/**/*.java', recursive=True)]
run('javac', '-nowarn', '-source', '17', '-target', '17', '-encoding', 'utf-8', '-cp', JAR + os.pathsep + SIG, '-d', 'work/cls', *java)
mine = glob.glob('work/cls/dev/zallax/pinball/PinballDualview*.class') + glob.glob('work/cls/dev/zallax/pinball/Patcher*.class')
import zipfile
with zipfile.ZipFile(SIG) as z:            # the signer (Apache 2.0), for the updates on the DDS itself
    z.extractall('work/sig', [n for n in z.namelist() if n.startswith('com/android/apksig/') and n.endswith('.class')])
with zipfile.ZipFile('work/sig.jar', 'w') as z:
    for f in glob.glob('work/sig/**/*.class', recursive=True): z.write(f, os.path.relpath(f, 'work/sig').replace('\\', '/'))
run('java', '-cp', BT + '/lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--min-api', '26', '--lib', JAR, '--classpath', 'work/cls', '--output', 'work/dex', 'work/sig.jar', *mine)
shutil.copy('work/dex/classes.dex', 'work/parts/classes.dex')
for a, b in (('aarch64', 'arm64-v8a'), ('x86_64', 'x86_64')):
    run(CLANG, '--target=%s-linux-android26' % a, '-shared', '-fPIC', '-O2', '-Wall', '-Wextra', '-Wl,-z,max-page-size=16384', '-s', '-o', 'work/parts/%s.so' % b, 'native/dual.c', '-llog', '-lEGL', '-ldl')
for f in ('key.p8', 'cert.der', 'lineage.bin'): shutil.copy('key/' + f, 'work/parts/' + f)
out = 'new-pokepinball-dual.apk'
run('java', '-cp', 'work/cls' + os.pathsep + SIG, 'dev.zallax.pinball.Patcher', release, 'work/parts', out, *([] if '--all' in sys.argv else ['arm64-v8a']))
run('java', '-jar', SIG, 'verify', '--min-sdk-version', '28', out)
print(out, os.path.getsize(out) >> 20, 'MB')
if '--install' in sys.argv: run(SDK + '/platform-tools/adb.exe', 'install', '-r', out)

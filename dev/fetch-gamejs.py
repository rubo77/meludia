#!/usr/bin/env python3
"""Fixed-point downloader for the runtime js hierarchy below assets/js/app.

The game lazy-loads its controllers, views and per-layout classes through
createjs LoadQueue manifests whose entries are literal strings inside the
js files. Seeds are the boot manifest plus the three asset-loader manifests
plus the 30 layout entry files; every downloaded file is scanned for further
references (gameBaseAppPath + "x" concatenations and plain quoted .js names)
until the set closes. Resumable: existing files are skipped.
"""
import os, re, time, urllib.request, urllib.error, urllib.parse
import concurrent.futures

BASE = 'https://web.meludia.com'
APPBASE = '/assets/js/app/'
WWW = '/var/tmp/devin/projects/meludia/payload/www'
UA = {'User-Agent': 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36'}

BOOT = [
    'app.js', 'router.js',
    'module/ModulePage.js', 'module/utils/ModuleAssetLoader.js',
    'target/TargetPage.js', 'target/utils/TargetAssetLoader.js', 'target/model/TargetModel.js',
    'exercise/ExercisePage.js', 'exercise/utils/ExerciseAssetLoader.js',
    'assets/game/screensAssets.js', 'exercise/utils/ScreenUtils.js',
    'assets/game/btExtend.js', 'assets/game/btReduce.js',
    'model/MainModel.js', 'exercise/utils/SoundPlayer.js', 'exercise/utils/SoundPlayer_AudioContext.js',
]
LOADER_FILES = [
    'exercise/model/GameModel.js', 'exercise/controller/GameController.js',
    'exercise/view/GameView.js', 'exercise/view/GameScreens.js',
    'exercise/view/GameScreenReception.js', 'exercise/view/GameScreenWin2.js',
    'exercise/view/GameScreenLose.js', 'exercise/view/GameScreenPauseV2.js',
    'exercise/view/GameInfoGr.js', 'exercise/view/GameBackground.js',
    'exercise/view/GameButtons.js', 'exercise/view/ScoringGrV2.js',
    'exercise/view/GameLayout.js', 'exercise/view/ExerciseBtBack.js',
    'exercise/view/layouts/LayoutButton.js', 'exercise/view/layouts/LayoutFooter.js',
    'exercise/view/layouts/LayoutBackground.js', 'exercise/view/layouts/LayoutElement.js',
    'exercise/view/layouts/LayoutButtonGroupEvents.js',
    'exercise/utils/GameLoader.js', 'exercise/utils/GameUtils.js',
    'exercise/utils/GameRulesChecker.js', 'exercise/utils/SoundHandler.js',
    'exercise/utils/PlayListFilter.js', 'exercise/utils/LexiconManager.js',
    'assets/game/btTarget.js', 'assets/game/objSon.js', 'assets/game/btPause.js',
    'assets/game/BarreScorring_coeur.js',
    'target/controller/TargetController.js', 'target/view/TargetView.js',
    'target/view/MenuModule.js', 'target/view/TargetBranchGr.js',
    'target/view/TargetBtPrevious.js', 'target/view/TargetBtBack.js',
    'target/view/TargetExercisesGr.js',
    'module/view/ModuleTargetGr.js', 'module/view/ModuleBranchGr.js',
    'module/view/ModuleTargetPadLock.js',
    'module/model/ModuleModel.js', 'module/controller/ModuleController.js',
    'module/view/ModuleView.js', 'module/view/ModuleMenuGr.js',
    'module/view/ModulesBtHome.js', 'module/view/ModulesBtBack.js',
    'module/view/ModuleTargetBorneGr.js', 'module/utils/ModuleUtils.js',
]
LAYOUT_CLASSES = [
    'Count', 'StableInstable', 'TensionResolution', 'MotifsMelodiques',
    'MusicalColor', 'CouleursAccords', 'Spatialisation', 'FormeSpatiale',
    'Density', 'DensityOctave', 'Similaire', 'Percussion', 'MicroMelody',
    'Gym', 'SpatialisationCentree', 'MicroRythmeBeginner', 'MicroRythmeClassic',
    'Renversement', 'ZigZag', 'ReconnaissanceFonctionelle', 'FormeSpatiale2',
    'CelluleRythmique', 'MoindreMouvement', 'ArcMelodique', 'ReconnaissanceTriades',
    'Cycle5Pas', 'IntervallesPrimitifs', 'ReconnaissanceFonctionnelleUnSon',
    'SystemePolaire', 'IntervallesPrimitifs3Bt',
]

def dest_for(rel):
    return os.path.join(WWW, APPBASE.lstrip('/'), rel)

def fetch(url, dest, tries=3):
    if os.path.exists(dest) and os.path.getsize(dest) > 0:
        return 'skip'
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    for attempt in range(tries):
        try:
            req = urllib.request.Request(url, headers=UA)
            r = urllib.request.urlopen(req, timeout=30)
            body = r.read()
            if r.status != 200 or len(body) < 30:
                time.sleep(0.5 + attempt)
                continue
            tmp = dest + '.part'
            open(tmp, 'wb').write(body)
            os.replace(tmp, dest)
            return 'ok'
        except urllib.error.HTTPError as e:
            if e.code in (403, 404):
                return 'http%d' % e.code
            time.sleep(0.5 + attempt)
        except Exception:
            time.sleep(0.5 + attempt)
    return 'fail'

def scan_refs(text, own_rel):
    out = set()
    # gameBaseAppPath + "x" bzw. umgekehrt
    for m in re.finditer(r'gameBaseAppPath\s*\+\s*"([^"]+?\.js)"', text):
        out.add(('app', m.group(1)))
    # url + "x.js" in einer layout-klasse: komponenten liegen unter
    # assets/game/layouts/<Class>/, die klasse selbst unter exercise/view/layouts/<Class>/
    layout_dir = os.path.dirname(own_rel)
    comp_dir = layout_dir
    mcls = re.match(r'exercise/view/layouts/([^/]+)', own_rel)
    if mcls:
        comp_dir = 'assets/game/layouts/' + mcls.group(1)
    for m in re.finditer(r'(?:this\.)?url\s*\+\s*"([^"/]+?\.js)"', text):
        out.add(('rel', comp_dir + '/' + m.group(1)))
    # einfach zitierte dateinamen mit endung .js (layout-komponenten)
    for m in re.finditer(r'"([A-Za-z0-9_+-]+?\.js)"', text):
        out.add(('rel', comp_dir + '/' + m.group(1)))
    return out

def main():
    seeds = set()
    for rel in BOOT + LOADER_FILES:
        seeds.add(('app', rel))
    for cls in LAYOUT_CLASSES:
        seeds.add(('app', 'exercise/view/layouts/%s/%s.js' % (cls, cls)))

    seen = set()
    stats = {}
    pending = seeds
    rounds = 0
    while pending and rounds < 8:
        rounds += 1
        batch = sorted(pending, key=lambda x: x[1])
        pending = set()
        jobs = []
        for kind, rel in batch:
            rel = rel.split('?')[0]
            if rel in seen:
                continue
            seen.add(rel)
            url = BASE + APPBASE + urllib.parse.quote(rel)
            jobs.append((rel, url, dest_for(rel)))
        if not jobs:
            continue
        print('runde %d: %d dateien' % (rounds, len(jobs)), flush=True)
        with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
            futs = {pool.submit(fetch, u, d): (rel, u, d) for (rel, u, d) in jobs}
            for fut in concurrent.futures.as_completed(futs):
                rel, u, d = futs[fut]
                res = fut.result()
                stats[res] = stats.get(res, 0) + 1
                if res not in ('ok', 'skip'):
                    if res in ('fail', 'http404'):
                        print('  %s %s' % (res, rel), flush=True)
                    continue
                try:
                    text = open(d, encoding='utf-8', errors='replace').read()
                except OSError:
                    continue
                for kind2, ref in scan_refs(text, rel):
                    ref = ref.split('?')[0]
                    if ref not in seen:
                        pending.add(('x', ref))
    print('gamejs fertig:', stats, flush=True)

if __name__ == '__main__':
    main()

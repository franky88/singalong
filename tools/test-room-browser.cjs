// Run after the opt-in RoomBrowserFixture is active and adb forwards port 18080.
// npm install --prefix work/browser-tests playwright-core --no-audit --no-fund
const { chromium } = require('../work/browser-tests/node_modules/playwright-core');
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const root = path.resolve(__dirname, '..');
const adb = path.join(process.env.ANDROID_HOME || path.join(process.env.LOCALAPPDATA,'Android','Sdk'), 'platform-tools','adb.exe');
const runAdb = (...args) => execFileSync(adb, ['-s',process.env.SINGALONG_EMULATOR || 'emulator-5556',...args], {encoding:'utf8',stdio:['ignore','pipe','pipe']}).trim();
const base = 'http://127.0.0.1:18080';
const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
const report = {checks:[],errors:[]};
const searchOnly = process.argv.includes('--search');
const lyricsOnly = process.argv.includes('--lyrics');
async function check(name, action) { await action(); report.checks.push(name); console.log(`PASS ${name}`); }
async function waitFor(action, timeout = 15000) { const until = Date.now()+timeout; let last; while(Date.now()<until) {try {const value = await action(); if (value) return value;}catch(e){last=e;} await delay(200);} throw last || Error('Timed out waiting for fixture'); }
async function state(page) { return page.evaluate(async()=> (await fetch('/v1/state')).json()); }
async function stageState(page) { return page.evaluate(async()=> (await fetch('/v1/stage')).json()); }
async function hostCommand(name) { runAdb('shell','run-as','com.singalong.app','touch',`files/room-fixture-${name}`); }
async function main() {
  const info = await waitFor(()=>JSON.parse(runAdb('shell','run-as','com.singalong.app','cat','files/room-fixture.json')));
  const executablePath = process.env.SINGALONG_CHROMIUM || path.join(process.env.LOCALAPPDATA,'ms-playwright','chromium_headless_shell-1248','chrome-headless-shell-win64','chrome-headless-shell.exe');
  const browser = await chromium.launch({executablePath, headless:true});
  const pages = [];
  try {
    const a = await browser.newContext({viewport:{width:390,height:844},deviceScaleFactor:1});
    const b = await browser.newContext({viewport:lyricsOnly ? {width:430,height:900} : {width:1120,height:900}});
    const one = await a.newPage(), two = await b.newPage();
    pages.push(one,two);
    for (const page of [one,two]) page.on('pageerror', error => report.errors.push(error.message));
    async function join(page,name) { await page.goto(base); await page.locator('#pair-panel').waitFor({state:'visible'}); await page.locator('#pair-name').fill(name); await page.locator('#code').fill(info.code); await page.locator('#join').click(); await page.locator('#room-panel').waitFor({state:'visible'}); await page.locator('.song button').first().waitFor(); }
    await check('Two isolated browser guests pair with the host code',async()=>{await join(one,'Alex'); await join(two,'Sam');});
    if (lyricsOnly) {
      const current = page => page.locator('#lyric-current');
      const status = page => page.locator('#lyric-status').textContent();
      const shows = (page, words) => waitFor(async () => await current(page).isVisible() && await current(page).textContent() === words);
      const both = words => Promise.all([shows(one, words), shows(two, words)]);
      await check('Paused LRC lyrics and next line agree on two mobile views while guests reserve', async () => {
        await both('Intro line');
        for (const page of pages) {
          assert.equal(await status(page), 'Lyrics paused');
          assert.equal(await page.locator('#lyric-next').textContent(), 'First chorus');
          assert(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
        }
        await Promise.all(pages.map(page => page.locator('.song button').first().click()));
        await waitFor(async () => await one.locator('#queue li').count() === 2 && await two.locator('#queue li').count() === 2);
        assert.equal((await state(one)).queue.length, 2);
      });
      await check('Resuming playback advances both phones to the timed chorus', async () => {
        await hostCommand('near-chorus');
        await waitFor(async () => (await stageState(one)).positionMs === 3200);
        await hostCommand('resume');
        const arrivals = await Promise.all(pages.map(async page => { await shows(page, 'First chorus'); return performance.now(); }));
        assert(Math.abs(arrivals[0] - arrivals[1]) < 1300, `cue arrival gap ${Math.abs(arrivals[0] - arrivals[1])} ms`);
        assert.equal(await status(one), 'Live lyrics');
        assert.equal(await status(two), 'Live lyrics');
      });
      await check('A delayed pre-seek response cannot restore the old lyric', async () => {
        let captured, release;
        const gate = new Promise(resolve => { release = resolve; });
        await one.route('**/v1/stage', async route => {
          if (captured) return route.continue();
          const response = await route.fetch();
          captured = await response.json();
          await gate;
          await route.fulfill({response}).catch(() => {});
        });
        try {
          await waitFor(() => captured);
          await hostCommand('bridge');
          await waitFor(async () => await current(one).isHidden());
          await one.evaluate(() => {
            window.lyricHistory = [];
            const line = document.getElementById('lyric-current');
            new MutationObserver(() => window.lyricHistory.push(line.textContent)).observe(line, {childList:true, subtree:true, characterData:true});
          });
          release();
          await both('Bridge <img src=x>');
          assert((await one.evaluate(() => window.lyricHistory)).every(text => text === '' || text === 'Bridge <img src=x>'));
          assert.equal(await one.locator('#lyric-current img').count(), 0);
          assert.equal(await status(one), 'Lyrics paused');
        } finally { release(); await one.unroute('**/v1/stage'); }
      });
      await check('An offline phone clears its lyrics and reconnects at the new host offset', async () => {
        await b.setOffline(true);
        await current(two).waitFor({state:'hidden'});
        await hostCommand('offset');
        await shows(one, 'First chorus');
        await b.setOffline(false);
        await both('First chorus');
        assert.equal(await two.locator('#lyric-next').textContent(), 'Bridge <img src=x>');
      });
      await check('Switching to MIDI follows its embedded spans and the live 150% tempo anchor', async () => {
        await hostCommand('midi');
        await both('Take a breath, let the day go');
        await hostCommand('midi-pause');
        await waitFor(async () => {
          const view = await stageState(one);
          return view.phase === 'PAUSED' && Math.abs(view.positionMs - 2000) < 15;
        });
        await waitFor(async () => await status(one) === 'Lyrics paused' && await status(two) === 'Lyrics paused');
        assert.equal(await one.locator('#lyric-current .sung').count(), 4);
        await hostCommand('tempo');
        await waitFor(async () => (await stageState(one)).tempoPercent === 150);
        await hostCommand('resume');
        const first = await waitFor(async () => { const view = await stageState(one); return view.phase === 'PLAYING' && view.positionMs > 2300 && view; });
        await delay(800);
        const second = await stageState(one);
        const rate = (second.positionMs - first.positionMs) / (second.sampledAtMs - first.sampledAtMs);
        assert(rate > 1.25 && rate < 1.75, `source rate ${rate}`);
        await both('Find a note and let it glow');
      });
      await check('Host sharing can be revoked and restored, and stopping clears both views', async () => {
        await hostCommand('share-off');
        await waitFor(async () => await status(one) === 'The host turned live lyrics off.' && await status(two) === 'The host turned live lyrics off.');
        assert.equal(await current(one).isHidden(), true);
        assert.equal(Object.hasOwn(await stageState(one), 'lines'), false);
        await hostCommand('share-on');
        await Promise.all(pages.map(page => current(page).waitFor({state:'visible'})));
        await hostCommand('stop');
        await waitFor(async () => await status(one) === 'Waiting for a song…' && await status(two) === 'Waiting for a song…');
        assert.equal(await current(two).isHidden(), true);
      });
      assert.deepEqual(report.errors, []);
      return;
    }
    if (searchOnly) {
      await check('Unicode search pages through 123 database results without duplicates', async()=>{
        await one.locator('#search').fill('ÉTOILE'); await waitFor(async()=>await one.locator('.song').count()===50);
        await one.locator('#more-songs').click(); await waitFor(async()=>await one.locator('.song').count()===100);
        await one.locator('#more-songs').click(); await waitFor(async()=>await one.locator('.song').count()===123);
        assert.equal(await one.locator('#more-songs').isHidden(),true);
        const names=await one.locator('.song strong').allTextContents(); assert.equal(new Set(names).size,123);
      });
      await check('A song beyond the first page can be reserved durably',async()=>{
        await one.locator('.song button').last().click();
        await waitFor(async()=> (await state(one)).queue.some(entry=>entry.song?.id==='browser-paging-122' && entry.singer==='Alex'));
        await one.locator('#pending').waitFor({state:'hidden'});
      });
      await check('A changed catalog restarts paging before appending more results', async()=>{
        await one.locator('#search').fill('Paging'); await waitFor(async()=>await one.locator('.song').count()===50);
        const revision=await one.evaluate(async()=> (await (await fetch('/v1/songs?q=Paging')).json()).revision);
        await hostCommand('search-change');
        await waitFor(async()=>await one.evaluate(async old=> (await (await fetch('/v1/songs?q=Paging')).json()).revision!==old,revision));
        await one.locator('#more-songs').click();
        await waitFor(async()=>await one.locator('#more-songs').isEnabled() && (await one.locator('#search-status').innerText()).startsWith('50 matching'));
        assert.equal(await one.locator('.song').count(),50);
        await one.locator('#more-songs').click(); await waitFor(async()=>await one.locator('.song').count()===100);
      });
      await check('A late search response cannot overwrite newer input', async()=>{
        await one.route('**/v1/songs?*',async route=>{if(new URL(route.request().url()).searchParams.get('q')==='Paging sample 12'){const response=await route.fetch();await delay(900);await route.fulfill({response});}else await route.continue();});
        await one.locator('#search').fill('Paging sample 12'); await delay(350);
        await one.locator('#search').fill('Paging sample 122'); await waitFor(async()=>await one.locator('.song').count()===1);
        await delay(1100); assert.equal(await one.locator('.song strong').innerText(),'Paging sample 122'); await one.unroute('**/v1/songs?*');
      });
      await check('Failed search can be retried without leaving the room',async()=>{
        await one.route('**/v1/songs?*',route=>route.fulfill({status:503,contentType:'application/json',body:JSON.stringify({error:'Temporary search failure'})}));
        await one.locator('#search').fill('Paging'); await one.locator('#retry-search').waitFor({state:'visible'});
        await one.unroute('**/v1/songs?*'); await one.locator('#retry-search').click(); await waitFor(async()=>await one.locator('.song').count()===50);
      });
      await check('Search and paging leave playback progressing and fit a mobile viewport',async()=>{
        const before=await state(one);await delay(1200);const after=await state(one);assert.equal(after.playing,true);assert.notEqual(after.positionMs,before.positionMs);
        assert(await one.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
        await one.screenshot({path:path.join(root,'artifacts','search-remote-0.7.png'),fullPage:true});
      });
      assert.deepEqual(report.errors,[]); return;
    }
    await check('Search is served by the Android library',async()=>{await one.locator('#search').fill('MIDI'); await waitFor(async()=> (await one.locator('.song').count())===1); assert.match(await one.locator('.song').innerText(),/MIDI/); await one.locator('#search').fill(''); await waitFor(async()=> (await one.locator('.song').count())>=2);});
    await check('Concurrent reservations appear in both live lineups',async()=>{await Promise.all([one.locator('.song button').first().click(),two.locator('.song button').first().click()]); await Promise.all([one.locator('#notice').waitFor({state:'visible'}),two.locator('#notice').waitFor({state:'visible'})]); await waitFor(async()=> await one.locator('#queue li').count()===2 && await two.locator('#queue li').count()===2); const view=await state(one); assert.deepEqual(new Set(view.queue.map(e=>e.singer)),new Set(['Alex','Sam'])); });
    await check('Host reordering propagates to both guests',async()=>{const before=(await state(one)).queue.map(e=>e.id); await hostCommand('reverse'); await waitFor(async()=> (await state(one)).queue[0].id===before[1]); await waitFor(async()=> (await one.locator('#queue li').first().innerText()).includes('Sam') === (await two.locator('#queue li').first().innerText()).includes('Sam')); });
    await check('Offline guest reconnects to the complete current queue',async()=>{await b.setOffline(true); await one.locator('.song button').last().click(); await waitFor(async()=> (await state(one)).queue.length===3); await b.setOffline(false); await waitFor(async()=> await two.locator('#queue li').count()===3); });
    await check('Lost confirmation and page reload retry exactly once',async()=>{
      let dropped=false, dropDone=false;
      await one.route('**/v1/queue',async route=>{ if (!dropped) { dropped=true; await route.fetch(); await route.abort('failed'); dropDone=true; } else await route.continue(); });
      await one.locator('.song button').first().click(); await waitFor(async()=> (await state(two)).queue.length===4); await waitFor(()=>dropDone); await one.locator('#pending').waitFor({state:'visible'}); await one.unroute('**/v1/queue'); await one.reload(); await one.locator('#room-panel').waitFor({state:'visible'}); await one.locator('#notice').waitFor({state:'visible'}); assert.equal((await state(one)).queue.length,4); assert.equal(await one.evaluate(()=>localStorage.getItem('singalong-pending-v1')),null);
    });
    await check('Playback advances while browsers reserve songs',async()=>{const before=await state(one); await delay(1200); const after=await state(one); assert.equal(after.playing,true); assert(after.positionMs!==before.positionMs);});
    await check('Mobile layout fits the viewport',async()=>{assert(await one.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)); await one.screenshot({path:path.join(root,'artifacts','remote-mobile-0.6.png'),fullPage:true}); await two.screenshot({path:path.join(root,'artifacts','remote-desktop-0.6.png'),fullPage:true});});
    await check('Song metadata is rendered as text',async()=>{ await one.route('**/v1/songs?*',async route=>{const response=await route.fetch();const data=await response.json();data.songs[0].title='<img src=x onerror=alert(1)>';await route.fulfill({response,json:data});});await one.locator('#search').fill('First');await waitFor(async()=> (await one.locator('#songs').innerText()).includes('<img'));assert.equal(await one.locator('#songs img').count(),0);await one.unroute('**/v1/songs?*'); });
    await check('Retry after host clears an unconfirmed request does not resurrect it',async()=>{
      await one.locator('#search').fill(''); await delay(500); let dropped=false, dropDone=false;
      await one.route('**/v1/queue',async route=>{if(!dropped){dropped=true;await route.fetch();await route.abort('failed');dropDone=true;}else await route.continue();});
      await one.locator('.song button').last().click();await waitFor(async()=> (await state(two)).queue.length===5);await waitFor(()=>dropDone);await hostCommand('clear');await waitFor(async()=> (await state(two)).queue.length===0);await one.unroute('**/v1/queue');await one.locator('#retry').click();await waitFor(async()=>await one.locator('#pending').isHidden());assert.equal((await state(one)).queue.length,0);
    });
    await check('Leaving revokes the guest cookie',async()=>{await two.locator('#leave').click();await two.locator('#pair-panel').waitFor({state:'visible'});assert.equal(await two.evaluate(async()=> (await fetch('/v1/state')).status),401);});
    assert.deepEqual(report.errors,[]);
  } catch (failure) {
    report.views = [];
    for (const [index,page] of pages.entries()) {
      report.views.push(await page.evaluate(async()=>({connection:document.getElementById('connection').textContent,error:document.getElementById('error').textContent,notice:document.getElementById('notice').textContent,queue:document.getElementById('queue').innerText,state:await (await fetch('/v1/state')).json()})).catch(error=>({error:error.message})));
      await page.screenshot({path:path.join(root,'artifacts',`remote-failure-${index}.png`),fullPage:true}).catch(()=>{});
    }
    throw failure;
  } finally { await browser.close(); }
}
main().catch(error=>{report.failure=error.stack;console.error(error);process.exitCode=1;}).finally(()=>{
  fs.mkdirSync(path.join(root,'artifacts'),{recursive:true});fs.writeFileSync(path.join(root,'artifacts',lyricsOnly?'room-lyrics-0.16-browser.json':searchOnly?'phase7-browser-tests.json':'phase6-browser-tests.json'),JSON.stringify(report,null,2));
  try{runAdb('shell','run-as','com.singalong.app','touch','files/stop-room-fixture');}catch(_){}
});

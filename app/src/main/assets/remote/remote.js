'use strict';
const $ = id => document.getElementById(id);
let roomId = '', paired = false, stream, pending = null, sending = false, songs = [], searchGeneration = 0, retrying = false;
let nextOffset = null, catalogRevision = null, searchBusy = false, searchText = '';
const storageKey = 'singalong-pending-v1';
try { pending = JSON.parse(localStorage.getItem(storageKey)); if (pending && (!pending.roomId || !pending.request?.requestId)) pending = null; } catch (_) { pending = null; }
function error(message = '') { $('error').textContent = message; $('error').hidden = !message; }
async function api(path, body, timeout = 12000) {
  const response = await fetch(path, {method: body ? 'POST' : 'GET', credentials:'same-origin', cache:'no-store', headers:body ? {'Content-Type':'application/json'} : {}, body:body ? JSON.stringify(body) : undefined, signal:AbortSignal.timeout(timeout)});
  const data = await response.json();
  if (!response.ok) { const failure = new Error(data.error || 'The host could not confirm this request.'); failure.status = response.status; throw failure; }
  return data;
}
const stage = new RemoteStage(api, () => unpair('Pair again to see live lyrics.'));
function pendingView() {
  $('pending').hidden = !pending;
  if (!pending) return;
  const same = pending.roomId === roomId;
  $('pending-message').textContent = same ? `Waiting for confirmation: ${pending.title}. Check the queue or retry; retries keep the same reservation ID.` : `An earlier room has an unconfirmed reservation for ${pending.title}. Check with the host before making a new reservation.`;
  $('retry').disabled = !same || sending || !paired;
  $('discard').disabled = sending;
}
function savePending(value) {
  // A reservation is sent only after its identity is durable in this browser.
  if (value) localStorage.setItem(storageKey, JSON.stringify(value)); else localStorage.removeItem(storageKey);
  pending = value; pendingView(); renderSongs();
}
function unpair(message) { paired = false; stream?.close(); stream = null; stage.disconnect(); ++searchGeneration; searchBusy = false; $('room-panel').hidden = true; $('pair-panel').hidden = false; $('connection').textContent = message; }
async function connect() {
  try {
    const info = await api('/v1/info'); roomId = info.roomId;
    if (info.paired) { paired = true; $('pair-panel').hidden = true; $('room-panel').hidden = false; $('guest-name').textContent = `You're in, ${info.name}.`; if (!$('singer').value) $('singer').value = info.name; error(); openEvents(); await search(); pendingView(); if (pending && pending.roomId === roomId) await sendPending(); }
    else unpair('Ready to join. Ask the host for the room code.');
    pendingView();
  } catch (_) { $('connection').textContent = 'Host unreachable. Keep SingAlong open on the same Wi-Fi. Reconnecting…'; if (!retrying) { retrying = true; setTimeout(() => { retrying = false; connect(); }, 3000); } }
}
function openEvents() {
  $('connection').textContent = 'Connected · Syncing the lineup…';
  stage.disconnect();
  stream?.close();
  const source = stream = new EventSource('/v1/events');
  source.addEventListener('state', event => {
    if (stream !== source) return;
    try {
      const view = JSON.parse(event.data);
      if (view.roomId !== roomId) { stage.disconnect(); connect(); return; }
      renderState(view);
      stage.follow(view.roomId, view.stageRevision);
      $('connection').textContent = 'Connected · Lineup updates live'; error();
    } catch (_) { error('The live view could not be read. Reconnecting…'); }
  });
  source.addEventListener('expired', () => { if (stream === source) unpair('Your session expired. Enter the current room code to rejoin.'); });
  source.onerror = () => {
    if (stream !== source) return;
    stage.disconnect();
    $('connection').textContent = 'Reconnecting to the host…';
    api('/v1/info').then(info => {
      if (stream !== source || source.readyState === EventSource.OPEN) return;
      if (!info.paired) unpair('Room closed or session expired. Ask the host to start a room.');
      else if (info.roomId !== roomId) connect();
    }).catch(() => {});
  };
}
function renderState(view) {
  $('current-title').textContent = view.current?.title || 'The stage is waiting.';
  $('current-detail').textContent = view.current ? `${view.currentSinger || view.current.artist} · ${Math.floor(view.positionMs / 60000)}:${String(Math.floor(view.positionMs / 1000) % 60).padStart(2,'0')}` : 'The host controls playback.';
  $('play-status').textContent = view.current ? (view.playing ? 'Now playing' : 'Paused') : 'Ready';
  $('queue-count').textContent = `${view.queue.length} SONG${view.queue.length === 1 ? '' : 'S'}`;
  $('queue').replaceChildren(...view.queue.map(entry => { const li = document.createElement('li'), detail = document.createElement('div'), title = document.createElement('strong'), singer = document.createElement('small'); title.textContent = entry.song?.title || 'Unavailable song'; singer.textContent = entry.singer || 'Singer to be announced'; detail.append(title,singer); li.append(detail); return li; }));
  $('queue-empty').hidden = view.queue.length > 0;
}
async function search(more = false) {
  if (!paired || (more && (searchBusy || nextOffset === null))) return;
  const generation = ++searchGeneration;
  if (!more) { songs = []; nextOffset = null; catalogRevision = null; searchText = $('search').value; renderSongs(); }
  searchBusy = true; $('more-songs').disabled = true; $('retry-search').hidden = true; $('search-status').textContent = 'Finding songs…';
  const paging = more ? `&offset=${nextOffset}&revision=${catalogRevision}` : '';
  try {
    const result = await api(`/v1/songs?q=${encodeURIComponent(searchText)}${paging}`);
    if (generation !== searchGeneration) return;
    songs = more ? songs.concat(result.songs) : result.songs;
    nextOffset = result.nextOffset ?? null; catalogRevision = result.revision;
    renderSongs(); $('search-status').textContent = `${songs.length} matching song${songs.length === 1 ? '' : 's'} shown${nextOffset !== null ? ' · More available' : ''}.`;
  } catch (failure) {
    if (generation !== searchGeneration) return;
    if (failure.status === 409) { await search(); return; }
    if (failure.status === 401) unpair(failure.message);
    else { $('search-status').textContent = 'Search could not finish. Try again.'; $('retry-search').hidden = false; }
  } finally {
    if (generation === searchGeneration) { searchBusy = false; $('more-songs').disabled = false; $('more-songs').hidden = nextOffset === null; }
  }
}
function renderSongs() {
  $('songs').replaceChildren(...songs.map(song => {
    const row = document.createElement('div'), info = document.createElement('div'), title = document.createElement('strong'), artist = document.createElement('small'), button = document.createElement('button');
    row.className = 'song'; info.className = 'song-info'; title.textContent = song.title; artist.textContent = `${song.artist} · ${song.format === 'MIDI' ? 'MIDI' : song.format === 'VIDEO' ? 'Video' : 'Audio'}`; button.textContent = 'Reserve +'; button.setAttribute('aria-label', `Reserve ${song.title}`); button.disabled = !!pending || sending;
    button.onclick = () => { const singer = $('singer').value.trim().replace(/\s+/g,' '); if (!singer || singer.length > 40 || /[\x00-\x1f\x7f-\x9f]/.test(singer)) { error('Enter a singer name of up to 40 characters.'); $('singer').focus(); return; }
      try { const bytes = crypto.getRandomValues(new Uint8Array(16)); savePending({roomId, title:song.title, request:{requestId:Array.from(bytes, b => b.toString(16).padStart(2,'0')).join(''),songId:song.id,singer}}); sendPending(); }
      catch (_) { error('Enable browser storage to safely send a reservation.'); }
    }; info.append(title,artist); row.append(info,button); return row;
  }));
  if (!songs.length) { const empty = document.createElement('p'); empty.textContent = 'No matching songs. Try a title or artist.'; $('songs').append(empty); }
}
async function sendPending() {
  if (!pending || sending || !paired || pending.roomId !== roomId) return;
  sending = true; pendingView(); renderSongs(); error();
  try { const accepted = await api('/v1/queue', pending.request); if (accepted.requestId !== pending.request.requestId) throw new Error('Confirmation did not match this reservation.'); const title = pending.title; savePending(null); $('notice').textContent = `${title} is reserved. You're in the lineup.`; }
  catch (failure) { error(failure.message || 'Connection lost. Retry to confirm your reservation.'); if (failure.status === 401) unpair('Pair again to confirm this pending reservation.'); }
  finally { sending = false; pendingView(); renderSongs(); }
}
$('pair-form').onsubmit = async event => { event.preventDefault(); $('join').disabled = true; error(); try { await api('/v1/pair', {code:$('code').value,singer:$('pair-name').value}); $('code').value = ''; await connect(); } catch (failure) { error(failure.message); } finally { $('join').disabled = false; } };
let debounce; $('search').oninput = () => {
  clearTimeout(debounce); ++searchGeneration; searchBusy = false; songs = []; nextOffset = null; renderSongs();
  $('more-songs').hidden = true; $('retry-search').hidden = true; $('search-status').textContent = 'Finding songs…';
  debounce = setTimeout(() => search(),250);
};
$('more-songs').onclick = () => search(true);
$('retry-search').onclick = () => search(songs.length > 0 && nextOffset !== null);
$('retry').onclick = sendPending;
$('discard').onclick = () => { try { savePending(null); error(); } catch (_) { error('Browser storage could not be updated.'); } };
$('leave').onclick = async () => { try { await api('/v1/logout', {}); unpair('You left the room. Your reservations stay in the lineup.'); } catch (failure) { error(failure.message); } };
window.addEventListener('online', connect);
window.addEventListener('offline', () => stage.disconnect());
document.addEventListener('visibilitychange', () => stage.visibilityChanged());
connect();

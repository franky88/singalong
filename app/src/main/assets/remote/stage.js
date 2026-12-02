'use strict';

class RemoteStage {
  constructor(request, onUnauthorized) {
    this.request = request;
    this.onUnauthorized = onUnauthorized;
    this.status = document.getElementById('lyric-status');
    this.current = document.getElementById('lyric-current');
    this.next = document.getElementById('lyric-next');
    this.epoch = 0;
    this.disconnect();
  }

  follow(roomId, revision) {
    if (!Number.isSafeInteger(revision) || revision < 0) return;
    if (this.roomId !== roomId) {
      this.reset();
      this.roomId = roomId;
      this.revision = -1;
    }
    if (revision > this.revision) {
      this.revision = revision;
      this.view = null;
      this.nextRequestAt = 0;
    }
    this.visibilityChanged();
    this.tick();
  }

  disconnect() {
    this.roomId = '';
    this.reset();
    this.show('Waiting for the host…');
  }

  reset() {
    ++this.epoch;
    clearInterval(this.timer);
    this.timer = null;
    this.view = null;
    this.samples = [];
    this.busy = false;
    this.nextRequestAt = 0;
    this.lastRequestAt = -Infinity;
  }

  visibilityChanged() {
    if (document.hidden) {
      if (this.timer !== null) this.reset();
      this.show('Waiting for a fresh lyric sample…');
    } else if (this.roomId && this.timer === null) {
      this.timer = setInterval(() => this.tick(), 80);
    }
  }

  tick() {
    if (!this.roomId || document.hidden || !navigator.onLine) return;
    const now = performance.now();
    this.render(now);
    if (!this.busy && now >= this.nextRequestAt && now - this.lastRequestAt >= 900) this.sample(now);
  }

  async sample(startedAt) {
    const epoch = this.epoch;
    this.busy = true;
    this.lastRequestAt = startedAt;
    this.nextRequestAt = startedAt + 2_000;
    try {
      const view = await this.request('/v1/stage', undefined, 3_000);
      const completedAt = performance.now();
      if (epoch !== this.epoch || view.roomId !== this.roomId || view.version !== 1 ||
          !Number.isSafeInteger(view.revision) || view.revision < this.revision) return;
      if (view.enabled) {
        // Estimate the monotonic clock offset with the four request/response timestamps (RFC 5905 §8).
        const {receivedAtMs, sentAtMs} = view;
        if (!Number.isFinite(receivedAtMs) || !Number.isFinite(sentAtMs) || sentAtMs < receivedAtMs) return;
        const offset = ((receivedAtMs - startedAt) + (sentAtMs - completedAt)) / 2;
        const roundTrip = Math.max(0, completedAt - startedAt - (sentAtMs - receivedAtMs));
        this.samples = [...this.samples.slice(-5), {offset, roundTrip}];
        this.clockOffset = this.samples.reduce((a, b) => a.roundTrip <= b.roundTrip ? a : b).offset;
      }
      this.revision = view.revision;
      this.view = view;
      this.receivedAt = completedAt;
      this.render(completedAt);
    } catch (failure) {
      if (epoch !== this.epoch) return;
      if (failure.status === 401) this.onUnauthorized();
      else {
        this.view = null;
        this.samples = [];
        this.show('Syncing lyrics…');
      }
    } finally {
      if (epoch === this.epoch) this.busy = false;
    }
  }

  render(now) {
    const view = this.view;
    if (!view || now - this.receivedAt > 4_500) return this.show('Syncing lyrics…');
    if (!view.enabled) return this.show('The host turned live lyrics off.');
    if (!view.songId || view.phase === 'IDLE' || view.phase === 'ENDED') return this.show('Waiting for a song…');
    if (view.phase === 'ERROR') return this.show('Lyrics are waiting for playback.');
    if (view.phase === 'PREPARING') return this.show('Waiting for playback…');
    if (!view.lines.length) return this.show('This song has no timed lyrics.');
    const elapsed = view.phase === 'PLAYING' ? Math.max(0, now + this.clockOffset - view.sampledAtMs) : 0;
    if (elapsed > 4_500) return this.show('Syncing lyrics…');
    const position = Math.min(view.durationMs, view.positionMs + elapsed * view.tempoPercent / 100) - view.offsetMs;
    if (view.untilMs !== null && position >= view.untilMs) {
      this.nextRequestAt = 0;
      return this.show('Syncing lyrics…');
    }
    let index = 0;
    while (index < view.lines.length && view.lines[index].atMs <= position) ++index;
    const current = view.lines[index - 1];
    const next = view.lines[index];
    let sung = 0;
    while (current && sung < current.spans.length && current.spans[sung].atMs <= position) ++sung;
    const message = view.phase === 'PAUSED' ? 'Lyrics paused' : 'Live lyrics';
    this.show(message, current, next, sung, view.revision);
  }

  show(message, current, next, sung = 0, revision = -1) {
    const key = `${message}/${revision}/${current?.atMs}/${next?.atMs}/${sung}`;
    if (key === this.rendered) return;
    this.rendered = key;
    if (this.status.textContent !== message) this.status.textContent = message;
    this.current.textContent = current?.spans.length ? '' : current ? current.text || '♪' : '';
    current?.spans.forEach((span, index) => {
      const word = document.createElement('span');
      word.textContent = span.text;
      if (index < sung) word.className = 'sung';
      this.current.append(word);
    });
    this.current.hidden = !current;
    this.next.textContent = next ? next.text || '♪' : '';
    this.next.hidden = !next;
  }
}

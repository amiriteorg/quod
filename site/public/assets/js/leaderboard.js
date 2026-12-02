(() => {
  const API = 'https://api.quod.app/v1';

  const TINTS = {
    tangerine: { name: 'Tangerine', f: '#f58a35', t: '#ffc089', r: '#b8520f', ink: '#0b0b0d' },
    ocean: { name: 'Ocean', f: '#3b8ef0', t: '#9ccbff', r: '#1a56a8', ink: '#ffffff' },
    iris: { name: 'Iris', f: '#7f6af0', t: '#c2b7ff', r: '#4a37a8', ink: '#ffffff' },
    rose: { name: 'Rose', f: '#f0588c', t: '#ffb0cb', r: '#9c2f66', ink: '#ffffff' },
    graphite: { name: 'Graphite', f: '#8e8e96', t: '#d0d0d6', r: '#4a4a52', ink: '#0b0b0d' },
  };

  const COLORS = {
    tangerine: '#f0782a',
    amber: '#d99400',
    coral: '#e04f3e',
    rose: '#e0457b',
    iris: '#6a55d6',
    ocean: '#1f7ae0',
    mint: '#0e9c78',
    graphite: '#6c6c72',
  };

  const TITLES = {
    solver: 'Solver',
    habit: 'Regular',
    purist: 'Purist',
    clean: 'Clean Hands',
    deep: 'Deep Diver',
    quick: 'Quickdraw',
    traveller: 'Time Traveller',
    completionist: 'Completionist',
    owl: 'Night Owl',
    ink: 'Inkslinger',
  };

  const SHOTS = {
    play: { src: '/assets/img/play.jpg', alt: 'Quod Sudoku gameplay with smart notes and remaining counts' },
    today: { src: '/assets/img/today.jpg', alt: 'Quod Today screen with Easy, Medium and Hard dailies' },
    themes: { src: '/assets/img/themes.jpg', alt: 'Quod Settings showing Clean, Book and Pixel styles and 5 app icons' },
    profile: { src: '/assets/img/profile.jpg', alt: 'Quod Me screen with accomplishments and profile customization' },
  };

  // Interactive tint switcher (in-memory only, no cookies or browser storage).
  const tintLabel = document.getElementById('tint-label');
  const tintBtns = Array.from(document.querySelectorAll('[data-tint]'));
  tintBtns.forEach((btn) => {
    btn.addEventListener('click', () => {
      const key = btn.dataset.tint;
      const spec = TINTS[key];
      if (!spec) return;
      const root = document.documentElement.style;
      root.setProperty('--tail-f', spec.f);
      root.setProperty('--tail-t', spec.t);
      root.setProperty('--tail-r', spec.r);
      root.setProperty('--accent', spec.f);
      root.setProperty('--accent-ink', spec.ink);
      if (tintLabel) tintLabel.textContent = spec.name;
      tintBtns.forEach((b) => {
        const on = b === btn;
        b.classList.toggle('is-active', on);
        b.setAttribute('aria-checked', on ? 'true' : 'false');
      });
    });
  });

  // Interactive phone screenshot switcher.
  const previewImg = document.getElementById('preview-img');
  const shotBtns = Array.from(document.querySelectorAll('[data-shot]'));
  shotBtns.forEach((btn) => {
    btn.addEventListener('click', () => {
      const spec = SHOTS[btn.dataset.shot];
      if (!spec || !previewImg) return;
      previewImg.src = spec.src;
      previewImg.alt = spec.alt;
      shotBtns.forEach((b) => {
        const on = b === btn;
        b.classList.toggle('is-active', on);
        b.setAttribute('aria-selected', on ? 'true' : 'false');
      });
    });
  });

  // Live leaderboard & players roster.
  const dailyList = document.getElementById('daily-list');
  const dailyMeta = document.getElementById('daily-meta');
  const playersList = document.getElementById('players-list');
  const playersMeta = document.getElementById('players-meta');
  const diffTabs = Array.from(document.querySelectorAll('[data-diff]'));
  const refreshBtn = document.getElementById('lb-refresh');

  if (!dailyList || !playersList) return;

  let activeDiff = 'easy';
  let expandedPlayer = null;
  let lastLoadedAt = 0;

  function formatTime(sec) {
    if (typeof sec !== 'number') return '—';
    const m = Math.floor(sec / 60);
    const s = sec % 60;
    return `${m}:${String(s).padStart(2, '0')}`;
  }

  function fastestBest(best) {
    if (!best) return null;
    for (const [label, key] of [['Hard', 'hard'], ['Med', 'medium'], ['Easy', 'easy']]) {
      if (typeof best[key] === 'number') return `${label} ${formatTime(best[key])}`;
    }
    return null;
  }

  function avatarNode(username, avatar) {
    const color = COLORS[avatar?.color] || COLORS.tangerine;
    const frame = avatar?.frame || 'none';
    const wrap = document.createElement('span');
    wrap.className = `lb-avatar lb-frame-${frame}`;
    wrap.style.setProperty('--av', color);

    if (avatar?.imageVersion) {
      const img = document.createElement('img');
      img.src = `${API}/users/${encodeURIComponent(username)}/avatar?v=${encodeURIComponent(avatar.imageVersion)}`;
      img.alt = '';
      img.loading = 'lazy';
      img.decoding = 'async';
      img.addEventListener('error', () => {
        img.remove();
        wrap.textContent = username.slice(0, 1).toUpperCase();
      });
      wrap.appendChild(img);
    } else {
      wrap.textContent = username.slice(0, 1).toUpperCase();
    }
    return wrap;
  }

  function metricBox(val, lbl) {
    const box = document.createElement('div');
    box.className = 'metric';
    const v = document.createElement('span');
    v.className = 'metric-val';
    v.textContent = val;
    const l = document.createElement('span');
    l.className = 'metric-lbl';
    l.textContent = lbl;
    box.append(v, l);
    return box;
  }

  function renderDaily(entries) {
    dailyList.textContent = '';
    if (!entries.length) {
      const li = document.createElement('li');
      li.className = 'lb-empty';
      li.textContent = 'No unassisted times on this board yet today.';
      dailyList.appendChild(li);
      return;
    }

    entries.forEach((item) => {
      const li = document.createElement('li');
      li.className = 'lb-item';

      const row = document.createElement('div');
      row.className = 'lb-row';

      const rank = document.createElement('span');
      rank.className = `lb-rank${item.rank <= 3 ? ` lb-top-${item.rank}` : ''}`;
      rank.textContent = String(item.rank);

      const av = avatarNode(item.username, item.avatar);

      const who = document.createElement('span');
      who.className = 'lb-who';
      const name = document.createElement('span');
      name.className = 'lb-name';
      name.textContent = item.username;
      who.appendChild(name);
      if (item.title && TITLES[item.title]) {
        const sub = document.createElement('span');
        sub.className = 'lb-sub';
        sub.textContent = TITLES[item.title];
        who.appendChild(sub);
      }

      const stat = document.createElement('span');
      stat.className = 'lb-stat';
      const main = document.createElement('span');
      main.className = 'lb-primary';
      main.textContent = formatTime(item.seconds);
      const sub = document.createElement('span');
      sub.className = item.mistakes === 0 ? 'lb-secondary lb-clean' : 'lb-secondary';
      sub.textContent = item.mistakes === 0 ? 'clean' : `${item.mistakes} mistakes`;
      stat.append(main, sub);

      row.append(rank, av, who, stat);
      li.appendChild(row);
      dailyList.appendChild(li);
    });
  }

  function renderPlayers(players) {
    playersList.textContent = '';
    if (!players.length) {
      const li = document.createElement('li');
      li.className = 'lb-empty';
      li.textContent = 'No accounts yet. Create one in Quod to appear here.';
      playersList.appendChild(li);
      return;
    }

    players.forEach((item, index) => {
      const pos = index + 1;
      const li = document.createElement('li');
      li.className = 'lb-item';

      const isOpen = expandedPlayer === item.username;
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'lb-row';
      btn.setAttribute('aria-expanded', isOpen ? 'true' : 'false');
      btn.addEventListener('click', () => {
        expandedPlayer = expandedPlayer === item.username ? null : item.username;
        renderPlayers(players);
      });

      const rank = document.createElement('span');
      rank.className = `lb-rank${pos <= 3 ? ` lb-top-${pos}` : ''}`;
      rank.textContent = String(pos);

      const av = avatarNode(item.username, item.avatar);

      const who = document.createElement('span');
      who.className = 'lb-who';
      const name = document.createElement('span');
      name.className = 'lb-name';
      name.textContent = item.username;
      who.appendChild(name);

      const subParts = [];
      if (item.title && TITLES[item.title]) subParts.push(TITLES[item.title]);
      if (item.bio) subParts.push(item.bio);
      if (subParts.length) {
        const sub = document.createElement('span');
        sub.className = 'lb-sub';
        sub.textContent = subParts.join(' · ');
        who.appendChild(sub);
      }

      const solved = item.stats?.solved ?? 0;
      const streak = item.stats?.streak ?? 0;
      const longest = item.stats?.longestStreak ?? 0;

      const stat = document.createElement('span');
      stat.className = 'lb-stat';
      const main = document.createElement('span');
      main.className = 'lb-primary';
      main.textContent = `${solved} solved`;
      stat.appendChild(main);

      const detail = streak > 0
        ? `${streak}d streak`
        : (longest > 0 ? `best ${longest}d` : fastestBest(item.stats?.best));
      if (detail) {
        const sec = document.createElement('span');
        sec.className = streak > 0 ? 'lb-secondary lb-streak' : 'lb-secondary';
        sec.textContent = detail;
        stat.appendChild(sec);
      }

      btn.append(rank, av, who, stat);
      li.appendChild(btn);

      if (isOpen) {
        const drawer = document.createElement('div');
        drawer.className = 'player-drawer';
        drawer.dataset.banner = item.banner || 'wash';
        drawer.style.setProperty('--pav', COLORS[item.avatar?.color] || COLORS.tangerine);

        if (item.bio) {
          const bio = document.createElement('p');
          bio.className = 'player-bio';
          bio.textContent = item.bio;
          drawer.appendChild(bio);
        }

        const metrics = document.createElement('div');
        metrics.className = 'player-metrics';
        metrics.append(
          metricBox(formatTime(item.stats?.best?.easy), 'Easy best'),
          metricBox(formatTime(item.stats?.best?.medium), 'Medium best'),
          metricBox(formatTime(item.stats?.best?.hard), 'Hard best'),
        );
        drawer.appendChild(metrics);

        const foot = document.createElement('p');
        foot.className = 'player-foot';
        const parts = [`Longest streak ${longest}d`];
        if (item.stats?.trophies) parts.push(`${item.stats.trophies} trophies`);
        if (item.joined) parts.push(`Joined ${item.joined}`);
        foot.textContent = parts.join(' · ');
        drawer.appendChild(foot);

        li.appendChild(drawer);
      }

      playersList.appendChild(li);
    });
  }

  async function loadDaily(diff) {
    activeDiff = diff;
    diffTabs.forEach((btn) => {
      const on = btn.dataset.diff === diff;
      btn.setAttribute('aria-selected', on ? 'true' : 'false');
      btn.classList.toggle('is-active', on);
    });
    if (dailyMeta) dailyMeta.textContent = 'Updating…';
    try {
      const res = await fetch(`${API}/public/leaderboards/today/${encodeURIComponent(diff)}?limit=50`, {
        headers: { Accept: 'application/json' },
      });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const data = await res.json();
      if (activeDiff !== diff) return;
      renderDaily(data.entries || []);
      const n = data.total ?? 0;
      if (dailyMeta) dailyMeta.textContent = `${data.date || 'Today'} · ${n} ${n === 1 ? 'ranked solve' : 'ranked solves'} without hints`;
    } catch {
      if (activeDiff !== diff) return;
      dailyList.textContent = '';
      const li = document.createElement('li');
      li.className = 'lb-empty';
      li.textContent = 'Couldn’t reach api.quod.app right now.';
      dailyList.appendChild(li);
      if (dailyMeta) dailyMeta.textContent = 'Offline';
    }
  }

  async function loadPlayers() {
    if (playersMeta) playersMeta.textContent = 'Updating…';
    try {
      const res = await fetch(`${API}/public/players?limit=50`, {
        headers: { Accept: 'application/json' },
      });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const data = await res.json();
      renderPlayers(data.players || []);
      const n = data.total ?? 0;
      if (playersMeta) playersMeta.textContent = `${n} ${n === 1 ? 'player' : 'players'} on Quod`;
    } catch {
      playersList.textContent = '';
      const li = document.createElement('li');
      li.className = 'lb-empty';
      li.textContent = 'Couldn’t reach api.quod.app right now.';
      playersList.appendChild(li);
      if (playersMeta) playersMeta.textContent = 'Offline';
    }
  }

  async function loadAll() {
    lastLoadedAt = Date.now();
    await Promise.all([loadDaily(activeDiff), loadPlayers()]);
  }

  diffTabs.forEach((btn) => {
    btn.addEventListener('click', () => loadDaily(btn.dataset.diff));
  });
  if (refreshBtn) {
    refreshBtn.addEventListener('click', loadAll);
  }
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible' && Date.now() - lastLoadedAt > 15000) {
      loadAll();
    }
  });

  loadAll();
})();

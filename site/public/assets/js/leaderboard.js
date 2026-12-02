(() => {
  const API = 'https://api.quod.app/v1';
  const root = document.getElementById('live-board');
  if (!root) return;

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

  const tabs = Array.from(root.querySelectorAll('[data-board]'));
  const listEl = root.querySelector('.lb-list');
  const metaEl = root.querySelector('.lb-meta');
  const refreshBtn = root.querySelector('.lb-refresh');

  let active = 'players';
  let lastLoadedAt = 0;

  function formatTime(sec) {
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

  function renderRows(items, mode) {
    listEl.textContent = '';
    if (!items.length) {
      const empty = document.createElement('li');
      empty.className = 'lb-empty';
      empty.textContent = mode === 'players'
        ? 'No accounts yet. Create one in Quod to appear here.'
        : 'No times on this board yet today.';
      listEl.appendChild(empty);
      return;
    }

    items.forEach((item, index) => {
      const li = document.createElement('li');
      li.className = 'lb-row';

      const rank = document.createElement('span');
      const pos = mode === 'players' ? index + 1 : item.rank;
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
      if (mode === 'players' && item.bio) subParts.push(item.bio);
      if (subParts.length) {
        const sub = document.createElement('span');
        sub.className = 'lb-sub';
        sub.textContent = subParts.join(' · ');
        who.appendChild(sub);
      }

      const stat = document.createElement('span');
      stat.className = 'lb-stat';
      if (mode === 'players') {
        const solved = item.stats?.solved ?? 0;
        const streak = item.stats?.streak ?? 0;
        const longest = item.stats?.longestStreak ?? 0;
        const main = document.createElement('span');
        main.className = 'lb-primary';
        main.textContent = `${solved} solved`;
        stat.appendChild(main);
        const detail = streak > 0
          ? `${streak}d streak`
          : (longest > 0 ? `best ${longest}d` : fastestBest(item.stats?.best));
        if (detail) {
          const streakEl = document.createElement('span');
          streakEl.className = streak > 0 ? 'lb-secondary lb-streak' : 'lb-secondary';
          streakEl.textContent = detail;
          stat.appendChild(streakEl);
        }
      } else {
        const main = document.createElement('span');
        main.className = 'lb-primary';
        main.textContent = formatTime(item.seconds);
        stat.appendChild(main);
        const sub = document.createElement('span');
        sub.className = 'lb-secondary';
        sub.textContent = item.mistakes === 0 ? 'clean' : `${item.mistakes}m`;
        stat.appendChild(sub);
      }

      li.append(rank, av, who, stat);
      listEl.appendChild(li);
    });
  }

  async function load(mode) {
    active = mode;
    tabs.forEach((btn) => {
      const on = btn.dataset.board === mode;
      btn.setAttribute('aria-selected', on ? 'true' : 'false');
      btn.classList.toggle('is-active', on);
    });
    metaEl.textContent = 'Updating…';
    try {
      const url = mode === 'players'
        ? `${API}/public/players?limit=50`
        : `${API}/public/leaderboards/today/${encodeURIComponent(mode)}?limit=50`;
      const res = await fetch(url, { headers: { Accept: 'application/json' } });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const data = await res.json();
      if (active !== mode) return;
      lastLoadedAt = Date.now();
      if (mode === 'players') {
        renderRows(data.players || [], mode);
        const n = data.total ?? 0;
        metaEl.textContent = `${n} ${n === 1 ? 'player' : 'players'} on Quod`;
      } else {
        renderRows(data.entries || [], mode);
        const n = data.total ?? 0;
        metaEl.textContent = `${data.date || 'Today'} · ${n} ${n === 1 ? 'solve' : 'solves'} without hints`;
      }
    } catch {
      if (active !== mode) return;
      listEl.textContent = '';
      const empty = document.createElement('li');
      empty.className = 'lb-empty';
      empty.textContent = 'Couldn’t reach api.quod.app right now.';
      listEl.appendChild(empty);
      metaEl.textContent = 'Offline';
    }
  }

  tabs.forEach((btn) => {
    btn.addEventListener('click', () => load(btn.dataset.board));
  });
  if (refreshBtn) {
    refreshBtn.addEventListener('click', () => load(active));
  }
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible' && Date.now() - lastLoadedAt > 15000) {
      load(active);
    }
  });

  load('players');
})();

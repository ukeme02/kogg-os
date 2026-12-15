(() => {
  'use strict';

  const get = selector => document.querySelector(selector);
  const all = selector => [...document.querySelectorAll(selector)];
  const two = value => String(value).padStart(2, '0');

  const names = {
    mini: 'Mini screen', tune: 'Settings', photo: 'Gallery', globe: 'Browser',
    chat: 'Messages', mail: 'Mail', music: 'Music', clock: 'Clock'
  };
  const svgNS = 'http://www.w3.org/2000/svg';
  for (const row of all('.icons[data-icons]')) {
    for (const id of row.dataset.icons.split(',')) {
      const icon = document.createElement('span');
      const svg = document.createElementNS(svgNS, 'svg');
      const use = document.createElementNS(svgNS, 'use');
      use.setAttribute('href', '#' + id);
      svg.append(use);
      icon.append(svg);
      if (!row.classList.contains('dock')) {
        const label = document.createElement('small');
        label.textContent = names[id];
        icon.append(label);
      }
      row.append(icon);
    }
  }

  const face = get('#face');
  const digits = get('#face .time');
  const dial = get('#face .dial');
  const [hourHand, minuteHand] = all('#face .dial i');
  const faces = ['Digital', 'Stacked', 'Analog'];
  const longDate = new Intl.DateTimeFormat('en-GB', {weekday: 'long', day: 'numeric', month: 'long'});
  const shortDate = new Intl.DateTimeFormat('en-GB', {weekday: 'short', day: 'numeric', month: 'short'});
  const day = new Intl.DateTimeFormat('en-GB', {weekday: 'long'});
  let style = 0;
  let clockTick;

  function updateClock() {
    clearTimeout(clockTick);
    const now = new Date();
    const hours = now.getHours();
    const minutes = now.getMinutes();
    const time = two(hours) + ':' + two(minutes);
    for (const slot of all('.time')) {
      if (slot === digits && style === 1) {
        slot.replaceChildren(two(hours), document.createElement('br'), two(minutes));
      } else {
        slot.textContent = time;
      }
    }
    for (const slot of all('.date')) slot.textContent = longDate.format(now);
    for (const slot of all('.shortdate')) slot.textContent = shortDate.format(now).replace(',', '').toUpperCase();
    for (const slot of all('.day')) slot.textContent = day.format(now);
    face.classList.toggle('stacked', style === 1);
    digits.hidden = style === 2;
    dial.hidden = style !== 2;
    hourHand.style.transform = 'rotate(' + (hours % 12 * 30 + minutes / 2) + 'deg)';
    minuteHand.style.transform = 'rotate(' + minutes * 6 + 'deg)';
    face.setAttribute('aria-label', faces[style] + ' clock, ' + time + '. Change clock face');
    clockTick = setTimeout(updateClock, 60000 - now.getSeconds() * 1000 - now.getMilliseconds());
  }
  face.addEventListener('click', () => {
    style = (style + 1) % faces.length;
    updateClock();
  });
  updateClock();

  const modes = all('.modes button[data-mode]');
  const dots = all('#dots i');
  const explain = get('#explain');
  const panels = {clock: face, alerts: get('#message'), music: get('#player'), tools: get('#timer'), lens: get('#lens')};
  panels.lens.addEventListener('click', () => {
    const review = panels.lens.classList.toggle('review');
    get('#lens span').textContent = review ? 'Sample photo' : 'Viewfinder';
    get('#lens i').textContent = review ? 'Back' : '';
    panels.lens.setAttribute('aria-label', review ? 'Return to the simulated camera' : 'Try the simulated shutter');
  });
  const hints = {
    clock: explain.textContent,
    alerts: 'Tap the sample message to read it. Tap again to hide the preview.',
    music: 'Play, pause or skip sample tracks. This preview is silent.',
    lens: 'Tap the shutter to review a sample photo. This demo never accesses your camera or saves a photo.',
    tools: 'Start a five-minute timer. You can switch pages and come back to check the time left.'
  };
  let current = 0;
  function show(index) {
    current = (index + modes.length) % modes.length;
    modes.forEach((button, i) => {
      const panel = panels[button.dataset.mode];
      button.setAttribute('aria-controls', panel.id);
      button.setAttribute('aria-pressed', String(i === current));
      panel.hidden = i !== current;
      dots[i].classList.toggle('active', i === current);
    });
    explain.textContent = hints[modes[current].dataset.mode];
  }
  modes.forEach((button, index) => button.addEventListener('click', () => show(index)));
  get('#mini-screen').addEventListener('keydown', event => {
    if (event.altKey || event.metaKey || event.ctrlKey) return;
    const next = {
      ArrowLeft: current - 1, ArrowRight: current + 1,
      ArrowUp: current - 1, ArrowDown: current + 1,
      Home: 0, End: modes.length - 1
    }[event.key];
    if (next === undefined) return;
    event.preventDefault();
    show(next);
    modes[current].focus({preventScroll: true});
  });
  show(0);

  const message = panels.alerts;
  const preview = get('#message span');
  const prompt = preview.textContent;
  message.setAttribute('aria-expanded', 'false');
  message.addEventListener('click', () => {
    const open = message.getAttribute('aria-expanded') !== 'true';
    message.setAttribute('aria-expanded', String(open));
    preview.textContent = open ? 'Meet at the café at four?' : prompt;
  });

  const wave = get('#player .wave');
  const title = get('#player strong');
  const play = get('#play');
  const tracks = ['Blue Hour', 'Soft Light', 'After Rain'];
  let track = 0;
  for (const height of [22, 45, 34, 65, 84, 56, 39, 70, 95, 62, 44, 72, 51, 90, 69, 45, 31, 20]) {
    const bar = document.createElement('i');
    bar.style.height = height + '%';
    bar.style.animationDelay = -wave.children.length * 0.13 + 's';
    wave.append(bar);
  }
  function skip(step) {
    track = (track + step + tracks.length) % tracks.length;
    title.textContent = tracks[track];
  }
  title.setAttribute('aria-live', 'polite');
  skip(0);
  get('#prev').addEventListener('click', () => skip(-1));
  get('#next').addEventListener('click', () => skip(1));
  play.setAttribute('aria-label', 'Play sample track');
  play.addEventListener('click', () => {
    const playing = panels.music.classList.toggle('playing');
    play.textContent = playing ? 'Ⅱ' : '▶';
    play.setAttribute('aria-label', playing ? 'Pause sample track' : 'Play sample track');
  });

  const start = get('#start');
  const count = get('#timer strong');
  const caption = get('#timer small');
  const duration = 5 * 60 * 1000;
  let remaining = duration;
  let deadline = 0;
  let timerTick;
  caption.setAttribute('aria-live', 'polite');
  count.setAttribute('role', 'timer');

  // Recompute from the deadline after background tabs throttle timers.
  function updateTimer() {
    clearTimeout(timerTick);
    if (deadline) remaining = Math.max(0, deadline - Date.now());
    if (!remaining) deadline = 0;
    const seconds = Math.ceil(remaining / 1000);
    count.textContent = two(Math.floor(seconds / 60)) + ':' + two(seconds % 60);
    caption.textContent = remaining ? 'Timer' : 'Time’s up';
    start.textContent = deadline ? 'Pause' : remaining && remaining < duration ? 'Resume' : 'Start';
    if (deadline) timerTick = setTimeout(updateTimer, remaining % 1000 || 1000);
  }
  start.addEventListener('click', () => {
    if (deadline) {
      remaining = Math.max(0, deadline - Date.now());
      deadline = 0;
    } else {
      deadline = Date.now() + (remaining || duration);
    }
    updateTimer();
  });
  get('#reset').addEventListener('click', () => {
    deadline = 0;
    remaining = duration;
    updateTimer();
  });
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden) {
      updateClock();
      updateTimer();
    }
  });
})();

const { test } = require('node:test');
const assert = require('node:assert/strict');
const { JSDOM } = require('jsdom');
const fs = require('node:fs');
const read = (name) => fs.readFileSync(__dirname + '/../app/src/main/assets/' + name, 'utf8');
function service(t, origin) {
  const dom = new JSDOM(
    '<main><button id="a">Первый</button><button id="b">Второй</button></main><section data-test-id="PLAYERBAR_DESKTOP"><button id="pause" aria-label="Пауза"></button></section><div data-test-id="VIBE_BLOCK"><button id="wave">Слушать</button></div>',
    { url: origin, runScripts: 'outside-only' },
  );
  t.after(() => dom.window.close());
  const d = dom.window.document;
  const nodes = Array.from(d.querySelectorAll('button'));
  nodes.forEach((button, i) => {
    button.getBoundingClientRect = () => ({
      width: 50,
      height: 40,
      left: 100 * i,
      right: 100 * i + 50,
      top: 0,
      bottom: 40,
    });
    button.scrollIntoView = () => {};
    button.onclick = () => (button.dataset.hit = '1');
  });
  d.elementFromPoint = (x) => nodes[Math.floor(x / 100)];
  dom.window.eval(read('music.js'));
  return { api: dom.window.__yanTv, d };
}

test('service adapter only styles Music, delegates OK, wave and transport to visible controls', (t) => {
  const { d, api } = service(t, 'https://music.yandex.ru/');
  api.configure({ accent: 1, kids: false });
  assert.ok(d.querySelector('style').textContent.includes('#4a9eff'));
  api.command('arrows');
  assert.equal(d.querySelector('[data-yan-focus]').id, 'wave');
  api.command('left');
  api.command('left');
  api.command('enter');
  assert.equal(d.getElementById('b').dataset.hit, '1');
  assert.equal(api.command('pause'), true);
  assert.equal(d.getElementById('pause').dataset.hit, '1');
  assert.equal(api.command('next'), false);
  api.wave();
  assert.equal(d.getElementById('wave').dataset.hit, '1');
  api.command('pointer');
  assert.equal(d.querySelector('[data-yan-focus]'), null);
});
test('sign-in and unrelated sites never initialize the adapter', (t) => {
  for (const url of [
    'https://passport.yandex.ru/auth',
    'https://music.yandex.ru.example.com/',
    'http://music.yandex.ru/',
  ]) {
    const { api, d } = service(t, url);
    assert.equal(api, undefined);
    assert.equal(d.querySelector('style'), null);
  }
});
test('likes follows the active account playlist link without toggling a like', (t) => {
  const { api, d } = service(t, 'https://music.yandex.ru/collection');
  const a = d.createElement('a');
  a.href = '/playlists/liked';
  a.textContent = 'Мне нравится';
  a.getBoundingClientRect = () => ({ width: 80, height: 40, left: 0, top: 80, right: 80, bottom: 120 });
  a.scrollIntoView = () => {};
  d.body.appendChild(a);
  d.elementFromPoint = () => a;
  let clicked = false;
  a.onclick = (e) => {
    e.preventDefault();
    clicked = true;
  };
  api.likes();
  assert.ok(clicked);
});

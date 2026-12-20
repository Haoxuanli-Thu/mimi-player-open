/* S2 mounts this fixture into the 2.7.1 QA WebView before taking its standard viewport capture. */
window.mountPressFixture = async function ({ dark = false, pressed = false } = {}) {
  const root = document.documentElement;
  root.dataset.style = "vinyl";
  root.dataset.theme = dark ? "dark" : "light";
  document.querySelector("#press-component-fixture")?.remove();

  const held = pressed ? " is-down" : "";
  const tone = pressed ? 2 : 0;
  const mark = (name) => icon(name);
  const round = (kind, glyph, more = "") =>
    `<button type="button" class="pr-pb ${kind}${held}" ${more}>${mark(glyph)}</button>`;
  const pill = (kind, title, glyph, more = "") =>
    `<button type="button" class="${kind}${held}" ${more}>${glyph ? mark(glyph) : ""}<span>${title}</span></button>`;
  const chip = (title, selected, count) =>
    `<button type="button" class="pr-chip${held}" aria-pressed="${selected}">${title}${count ? `<small>${count}</small>` : ""}</button>`;
  const segment = (title, i) =>
    `<button type="button" aria-pressed="${i === tone}">${title}</button>`;

  const fixture = document.createElement("main");
  fixture.id = "press-component-fixture";
  fixture.innerHTML = `
    <style>
      #press-component-fixture { position: fixed; z-index: 2147483647; inset: 0; overflow: hidden; background: var(--pr-canvas) var(--grain); background-size: 140px 140px; }
      #press-component-fixture > .fixture-row { position: absolute; left: 24px; right: 24px; display: flex; gap: 12px; align-items: center; }
      #press-component-fixture .fixture-copy { position: absolute; left: 24px; right: 24px; }
      #press-component-fixture .fixture-copy > span { display: inline-block; }
      #press-component-fixture * { transition: none !important; }
    </style>
    <div class="fixture-row" style="top:24px;height:66px">
      ${round("", "repeat")} ${round("is-ink", "play")} ${round("is-bare", "back")}
      ${round("selected", "heart")} ${round("", "close", "disabled")}
    </div>
    <div class="fixture-row" style="top:106px;height:46px">
      ${pill("pr-ip", "播放全部", "play")}
      ${pill("pr-pp", "随机", "shuffle")}
      ${pill("pr-pp is-small", "更多", "", "disabled")}
    </div>
    <div class="fixture-row" style="top:168px;height:38px">
      ${pill("pr-ip is-small", "确定", "check")}
      ${pill("pr-pp is-small", "已选择", "", 'aria-pressed="true"')}
      ${pill("pr-pp is-small", "取消", "close")}
    </div>
    <div class="fixture-row" style="top:222px">
      ${chip("全部", false, "12")} ${chip("收藏", true, "3")}
      <button type="button" class="pr-chip" disabled>无字幕</button>
    </div>
    <div class="fixture-row" style="top:272px">
      <div class="pr-seg">${["浅色", "智能入夜", "深色"].map(segment).join("")}</div>
      <span class="pr-switch"></span><span class="pr-switch is-on"></span>
    </div>
    <div class="fixture-row" style="top:330px">
      <div class="pr-search" style="width:100%">
        ${mark("search")}<input aria-label="搜索" placeholder="搜索作品和曲目" ${pressed ? 'value="钢琴"' : ""}>
        ${pressed ? `<button class="pr-pb is-bare" type="button" aria-label="清除搜索">${mark("close")}</button>` : ""}
      </div>
    </div>
    <div class="fixture-row" style="top:398px;height:112px">
      <span class="pr-pressing pr-tint-plum" style="width:136px;height:108px">
        ${MimiPress.disc({ size: 106, style: "left:30px;top:1px" })}
        <span class="pr-sleeve" style="position:absolute;width:108px;height:108px">${MimiPress.sleevePrint("sun", "夜")}</span>
      </span>
      <span class="pr-tint-bottle" style="position:relative;width:106px;height:106px">
        ${MimiPress.disc({ size: 106, label: false })}
      </span>
      <span class="pr-sleeve pr-tint-cobalt" style="width:106px;height:106px">${MimiPress.sleevePrint("moon", "海")}</span>
    </div>
    <div class="fixture-copy" style="top:536px"><span class="pr-display">原声架</span></div>
    <div class="fixture-copy" style="top:586px;width:235px">
      <span class="pr-title" style="display:block">夏日与海边的钢琴小夜曲</span>
    </div>
    <div class="fixture-copy" style="top:660px"><span class="pr-section">最近常听</span></div>
    <div class="fixture-copy" style="top:690px"><span class="pr-row-title">夏日小夜曲 · Piano Session</span></div>
    <div class="fixture-copy" style="top:720px;width:158px"><span class="pr-body" style="display:block">一场与夏天有关的梦，和很久以前的约定。</span></div>
    <div class="fixture-copy" style="top:770px"><span class="pr-meta">十二首 · 48 分钟</span></div>
    <div class="fixture-copy" style="top:800px">
      <span class="pr-label">A01 09:42</span> <span class="pr-time">09:42 / 12:00</span>
    </div>
    <div class="fixture-copy" style="top:795px;left:300px"><span class="pr-numeral">42</span></div>`;
  document.body.appendChild(fixture);

  const faces = [
    ['400 38px "Noto Serif SC"', "原声架夏日与海边的钢琴小夜曲最近常听夜海"],
    ['500 42px "JetBrains Mono"', "42"],
    ['600 11px "JetBrains Mono"', "A01 09:42"],
  ];
  await Promise.all(faces.map(([font, sample]) => document.fonts.load(font, sample)));
  await document.fonts.ready;
  return fixture;
};

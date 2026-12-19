(function () {
  var canvas = document.getElementById("galaxy-canvas");
  if (!canvas) return;
  var ctx = canvas.getContext("2d");

  var TAU = Math.PI * 2;
  var TILT = -0.16;
  var DISK_TILT = -0.05;
  var DISK_SQUASH = 0.3;
  var ORBIT_RATIO = 0.42;

  // 围绕黑洞运行的信息（模拟数据）
  var DEFAULT_ORBS = [
    {
      label: "BigRiver",
      kicker: "About",
      title: "BigRiver · 前端学习者",
      text: "大二在读，计算机科学与技术专业，现居江西南昌。喜欢把页面做得干净、好看、好用。",
      points: ["身份：大二学生 · 计算机科学与技术", "所在地：江西南昌", "擅长：前端页面美化"]
    },
    {
      label: "技术栈",
      kicker: "Stack",
      title: "我在用的前端技术",
      text: "以 HTML / CSS 打底，用 Vue 做页面，也在补 TypeScript、Ajax 与跨端开发的部分。",
      points: [
        "语言：HTML、CSS、JavaScript、TypeScript",
        "框架：Vue 2、Vue 3",
        "数据交互：Ajax",
        "跨端：uni-app"
      ]
    },
    {
      label: "擅长",
      kicker: "Strength",
      title: "把页面做好看",
      text: "最花心思的地方是页面美化：布局、配色、间距与细节状态，尽量让界面看起来舒服。",
      points: ["页面美化与视觉细节", "HTML / CSS 布局与还原", "响应式适配与基础动效"]
    },
    {
      label: "在校学习",
      kicker: "Study",
      title: "计算机科学与技术 · 大二",
      text: "在校学习计算机科学与技术，课程之外用做小页面的方式练习前端，边做边补基础。",
      points: ["专业：计算机科学与技术", "年级：大二", "方向：Web 前端"]
    },
    {
      label: "喜好",
      kicker: "Hobby",
      title: "写代码之外",
      text: "喜欢打羽毛球，跑动和挥拍的时候脑子最放松，回来写页面也更有耐心。",
      points: ["爱好：羽毛球", "习惯：边做项目边记笔记"]
    },
    {
      label: "联系方式",
      kicker: "Contact",
      title: "想聊聊？随时找我",
      text: "技术交流、项目合作或者页面上的想法，都欢迎来 GitHub 找我。",
      points: ["GitHub：github.com/BigRiver-Teacher", "城市：江西南昌"]
    }
  ];

  // 实际展示的数据：优先读取 data/content.json（后台可编辑）
  var ORBS = DEFAULT_ORBS.slice();
  var SITE = null;

  var reduceMotion =
    window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;

  var w = 0,
    h = 0,
    cx = 0,
    cy = 0,
    dpr = 1,
    R = 96,
    maxA = 240;

  var bgGrad = null;
  var stars = [];
  var dust = [];
  var sparks = [];
  var sprites = [];
  var bloomLayer = null;
  var diskLayer = null;
  var shadowLayer = null;
  var photonLayer = null;
  var layerSize = { bloom: 0, disk: 0, shadow: 0, photon: 0 };

  var positions = [];
  var animTime = 0;
  var lastTs = 0;
  var hoverIndex = -1;
  var openIndex = -1;
  var pinnedIndex = -1;
  var closeTimer = null;
  var suppressOutside = false;
  var hoveringHole = false;
  var holeHover = 0;
  var expandState = 0;
  var expanding = false;
  var expandingStart = 0;
  var collapsing = false;
  var collapseStart = 0;
  var coverScale = 1;
  var rafId = null;

  // 每个光点的专属颜色，用于光点、连线与详情框
  var ORB_COLORS = [
    "255,196,120",
    "122,162,255",
    "177,140,255",
    "255,150,170",
    "120,220,210",
    "255,222,150"
  ];

  function rand(a, b) {
    return a + Math.random() * (b - a);
  }

  function makeGlow(rgb) {
    var size = 64;
    var c = document.createElement("canvas");
    c.width = c.height = size;
    var g = c.getContext("2d");
    var grd = g.createRadialGradient(size / 2, size / 2, 0, size / 2, size / 2, size / 2);
    grd.addColorStop(0, "rgba(255,255,255,0.95)");
    grd.addColorStop(0.16, "rgba(" + rgb + ",0.85)");
    grd.addColorStop(0.5, "rgba(" + rgb + ",0.26)");
    grd.addColorStop(1, "rgba(" + rgb + ",0)");
    g.fillStyle = grd;
    g.fillRect(0, 0, size, size);
    return c;
  }

  function buildSprites() {
    sprites = ORB_COLORS.map(makeGlow);
  }

  function createLayer(cssSize, painter, maxPx) {
    var px = Math.max(2, Math.round(cssSize * dpr));
    if (maxPx && px > maxPx) px = maxPx;
    var scale = px / cssSize;
    var c = document.createElement("canvas");
    c.width = c.height = px;
    var g = c.getContext("2d");
    g.scale(scale, scale);
    g.translate(cssSize / 2, cssSize / 2);
    painter(g, R);
    return c;
  }

  // 引力光晕：黑洞外圈的暖色到冷色渐变
  function paintBloom(g, s) {
    var warm = g.createRadialGradient(0, 0, s * 0.8, 0, 0, s * 9);
    warm.addColorStop(0, "rgba(255,186,118,0.30)");
    warm.addColorStop(0.12, "rgba(216,100,54,0.20)");
    warm.addColorStop(0.3, "rgba(132,40,44,0.13)");
    warm.addColorStop(0.58, "rgba(64,24,58,0.06)");
    warm.addColorStop(1, "rgba(22,18,52,0)");
    g.fillStyle = warm;
    g.beginPath();
    g.arc(0, 0, s * 9, 0, TAU);
    g.fill();

    // 左上方偏冷的星光，参考图里的蓝白色高光
    var cool = g.createRadialGradient(-s * 0.75, -s * 0.85, 0, -s * 0.75, -s * 0.85, s * 3.4);
    cool.addColorStop(0, "rgba(158,198,255,0.14)");
    cool.addColorStop(0.45, "rgba(96,130,255,0.055)");
    cool.addColorStop(1, "rgba(36,60,180,0)");
    g.fillStyle = cool;
    g.beginPath();
    g.arc(-s * 0.75, -s * 0.85, s * 3.4, 0, TAU);
    g.fill();

    // 贴着黑洞内侧的亮带：参考图里那条横贯的高光
    g.save();
    g.globalCompositeOperation = "lighter";
    g.scale(1, 0.16);
    var band = g.createRadialGradient(0, 0, s * 0.92, 0, 0, s * 3.6);
    band.addColorStop(0, "rgba(255,250,236,0.42)");
    band.addColorStop(0.18, "rgba(255,232,186,0.24)");
    band.addColorStop(0.45, "rgba(255,190,128,0.1)");
    band.addColorStop(1, "rgba(200,120,70,0)");
    g.fillStyle = band;
    g.beginPath();
    g.arc(0, 0, s * 3.6, 0, TAU);
    g.fill();
    g.restore();
  }

  // 柔光云团：椭圆径向渐变，堆叠后形成云雾状质感
  function blob(g, x, y, rx, ry, rot, rgb, alpha) {
    g.save();
    g.translate(x, y);
    g.rotate(rot || 0);
    var grd = g.createRadialGradient(0, 0, 0, 0, 0, rx);
    grd.addColorStop(0, "rgba(" + rgb + "," + alpha.toFixed(3) + ")");
    grd.addColorStop(0.42, "rgba(" + rgb + "," + (alpha * 0.56).toFixed(3) + ")");
    grd.addColorStop(0.74, "rgba(" + rgb + "," + (alpha * 0.18).toFixed(3) + ")");
    grd.addColorStop(1, "rgba(" + rgb + ",0)");
    g.fillStyle = grd;
    g.beginPath();
    g.ellipse(0, 0, rx, ry, 0, 0, TAU);
    g.fill();
    g.restore();
  }

  // 吸积盘：由大量柔光云团堆叠出的云雾盘面，绕黑洞旋转
  function paintDisk(g, s) {
    var inner = s * 1.14;
    var outer = s * 7.4;

    // 温度底色：内白热 → 金 → 橙红 → 暗红
    var base = g.createRadialGradient(0, 0, inner * 0.96, 0, 0, outer);
    base.addColorStop(0, "rgba(255,252,242,1)");
    base.addColorStop(0.05, "rgba(255,232,180,0.97)");
    base.addColorStop(0.14, "rgba(255,182,94,0.9)");
    base.addColorStop(0.3, "rgba(220,102,48,0.68)");
    base.addColorStop(0.55, "rgba(140,44,44,0.4)");
    base.addColorStop(0.8, "rgba(70,20,40,0.16)");
    base.addColorStop(1, "rgba(38,10,26,0)");
    g.fillStyle = base;
    g.beginPath();
    g.arc(0, 0, outer, 0, TAU);
    g.arc(0, 0, inner * 0.96, 0, TAU, true);
    g.fill();

    g.save();
    g.beginPath();
    g.arc(0, 0, outer, 0, TAU);
    g.arc(0, 0, inner * 0.98, 0, TAU, true);
    g.clip();
    g.globalCompositeOperation = "lighter";

    // 云雾碎絮：沿圆周方向拉长的柔光团
    for (var i = 0; i < 640; i++) {
      var t = Math.pow(Math.random(), 1.3);
      var radius = inner + t * (outer - inner);
      var heat = 1 - t;
      var ang = rand(0, TAU);
      var rx = s * rand(0.13, 0.46) * (1 + t * 1.7);
      var ry = rx * rand(0.24, 0.54);
      var rgb =
        Math.round(150 + heat * 105) +
        "," +
        Math.round(64 + heat * 150) +
        "," +
        Math.round(42 + heat * 152);
      blob(g, Math.cos(ang) * radius, Math.sin(ang) * radius, rx, ry, ang + Math.PI / 2, rgb, rand(0.015, 0.075) * (0.4 + heat));
    }

    // 内圈致密亮云
    for (var k = 0; k < 150; k++) {
      var t2 = Math.pow(Math.random(), 2.3);
      var r2 = inner * (1 + t2 * 1.3);
      var a2 = rand(0, TAU);
      var rr = s * rand(0.06, 0.2);
      blob(g, Math.cos(a2) * r2, Math.sin(a2) * r2, rr, rr * 0.5, a2 + Math.PI / 2, "255,240,210", rand(0.05, 0.16));
    }

    // 同心涟漪：参考图里一圈圈的细纹，做得极淡
    for (var m = 0; m < 96; m++) {
      var mt = m / 96;
      var mr = inner * (1.02 + Math.pow(mt, 1.12) * 6.2);
      g.beginPath();
      g.arc(0, 0, mr, 0, TAU);
      g.strokeStyle = "rgba(255," + Math.round(226 - mt * 60) + "," + Math.round(198 - mt * 90) + "," + (0.05 - mt * 0.038).toFixed(3) + ")";
      g.lineWidth = s * (0.006 + (1 - mt) * 0.006);
      g.stroke();
    }

    g.restore();
    g.globalCompositeOperation = "source-over";

    // 内外边缘羽化
    g.globalCompositeOperation = "destination-in";
    var mask = g.createRadialGradient(0, 0, inner * 0.92, 0, 0, outer);
    mask.addColorStop(0, "rgba(0,0,0,0)");
    mask.addColorStop(0.05, "rgba(0,0,0,1)");
    mask.addColorStop(0.55, "rgba(0,0,0,0.92)");
    mask.addColorStop(0.82, "rgba(0,0,0,0.4)");
    mask.addColorStop(1, "rgba(0,0,0,0)");
    g.fillStyle = mask;
    g.fillRect(-outer, -outer, outer * 2, outer * 2);
    g.globalCompositeOperation = "source-over";
  }

  // 事件视界：不透明的黑色圆体，带一点冷调光泽
  function paintShadow(g, s) {
    g.save();
    g.beginPath();
    g.arc(0, 0, s, 0, TAU);
    g.clip();

    // 纯黑主体，边缘快速收干，避免透出盘面
    var core = g.createRadialGradient(0, 0, s * 0.9, 0, 0, s);
    core.addColorStop(0, "rgba(0,0,0,1)");
    core.addColorStop(0.82, "rgba(0,0,0,1)");
    core.addColorStop(0.95, "rgba(0,0,0,0.96)");
    core.addColorStop(1, "rgba(0,0,0,0)");
    g.fillStyle = core;
    g.fillRect(-s, -s, s * 2, s * 2);

    // 光泽：左上方的冷色高光
    var gloss = g.createRadialGradient(-s * 0.34, -s * 0.36, 0, -s * 0.34, -s * 0.36, s * 0.86);
    gloss.addColorStop(0, "rgba(126,140,172,0.16)");
    gloss.addColorStop(0.42, "rgba(72,82,108,0.07)");
    gloss.addColorStop(1, "rgba(0,0,0,0)");
    g.fillStyle = gloss;
    g.fillRect(-s, -s, s * 2, s * 2);

    // 底缘被盘面照亮的暖色反光
    var warm = g.createRadialGradient(0, s * 0.72, 0, 0, s * 0.72, s * 0.72);
    warm.addColorStop(0, "rgba(168,104,58,0.16)");
    warm.addColorStop(0.6, "rgba(110,64,40,0.06)");
    warm.addColorStop(1, "rgba(0,0,0,0)");
    g.fillStyle = warm;
    g.fillRect(-s, -s, s * 2, s * 2);

    g.restore();
  }

  // 光子环：贴边的细亮环，右下方最亮；上方带透镜化的盘面切线光丝
  function paintPhoton(g, s) {
    g.save();
    g.globalCompositeOperation = "lighter";

    // 环外柔和辉光
    var glow = [
      { r: 1.04, w: 0.1, a: 0.1 },
      { r: 1.14, w: 0.16, a: 0.055 },
      { r: 1.3, w: 0.24, a: 0.03 }
    ];
    for (var i = 0; i < glow.length; i++) {
      g.beginPath();
      g.arc(0, 0, s * glow[i].r, 0, TAU);
      g.strokeStyle = "rgba(255,196,150," + glow[i].a + ")";
      g.lineWidth = s * glow[i].w;
      g.stroke();
    }

    // 环本体：按角度决定亮度与粗细
    var steps = 180;
    for (var k = 0; k < steps; k++) {
      var a0 = (k / steps) * TAU;
      var a1 = a0 + TAU / steps + 0.008;
      var beam = Math.pow(0.5 + 0.5 * Math.cos(a0 - 1.15), 1.9);
      g.beginPath();
      g.arc(0, 0, s * 1.006, a0, a1);
      g.strokeStyle = "rgba(255,246,232," + (0.16 + 0.72 * beam).toFixed(3) + ")";
      g.lineWidth = Math.max(1, s * (0.004 + 0.007 * beam));
      g.stroke();
    }

    // 上方被引力弯折的盘面：沿切线的细光丝
    for (var j = 0; j < 90; j++) {
      var ang = Math.PI * 1.06 + Math.random() * Math.PI * 0.86;
      var rr = s * (1.01 + Math.pow(Math.random(), 1.4) * 0.16);
      g.beginPath();
      g.arc(0, 0, rr, ang, ang + rand(0.03, 0.2));
      g.strokeStyle =
        "rgba(255," +
        Math.round(rand(178, 238)) +
        "," +
        Math.round(rand(112, 190)) +
        "," +
        rand(0.08, 0.42).toFixed(3) +
        ")";
      g.lineWidth = s * rand(0.003, 0.01);
      g.stroke();
    }

    g.restore();
  }

  function buildScene() {
    var maxR = Math.hypot(w, h) * 0.52;

    stars = [];
    var starCount = Math.max(140, Math.min(420, Math.round((w * h) / 6200)));
    for (var i = 0; i < starCount; i++) {
      stars.push({
        r: rand(30, maxR),
        a: rand(0, TAU),
        size: rand(0.35, 1.45),
        phase: rand(0, TAU),
        tw: rand(0.6, 1.6),
        drift: rand(0.3, 1)
      });
    }

    // 星系旋臂星尘
    dust = [];
    var perArm = Math.round(Math.max(110, Math.min(300, (w * h) / 5000)) / 2);
    var dustR = Math.min(w * 0.46, h * 0.8);
    for (var arm = 0; arm < 2; arm++) {
      for (var j = 0; j < perArm; j++) {
        var t = Math.pow(Math.random(), 0.7);
        dust.push({
          r: 40 + t * dustR,
          a: arm * Math.PI + t * 3 + rand(-0.3, 0.3),
          size: rand(0.7, 2.2),
          alpha: rand(0.05, 0.32) * (1 - t * 0.55),
          tint: Math.random() < 0.55 ? "122,162,255" : Math.random() < 0.6 ? "177,140,255" : "255,176,110",
          tw: rand(0, TAU)
        });
      }
    }

    // 装饰性小光点：仅作点缀，没有文字
    sparks = [];
    var sparkCount = Math.max(140, Math.min(340, Math.round((w * h) / 8200)));
    for (var k = 0; k < sparkCount; k++) {
      var radius = rand(R * 1.5, maxR * 0.95);
      sparks.push({
        r: radius,
        a: rand(0, TAU),
        speed: rand(0.02, 0.09) * (radius > R * 4 ? 1 : 1.6),
        wobble: rand(2, 12),
        phase: rand(0, TAU),
        tw: rand(0.8, 2.4),
        size: rand(1.1, 3.4),
        alpha: rand(0.18, 0.7),
        sprite: sprites[Math.floor(Math.random() * sprites.length)]
      });
    }
  }

  function layoutOrbits() {
    for (var i = 0; i < ORBS.length; i++) {
      var o = ORBS[i];
      o.orbitA = maxA * (0.5 + i * 0.095);
      o.speed = 0.095 - i * 0.007;
      o.phase = (i / ORBS.length) * TAU * 1.25;
      o.lag = 0;
      o.frozen = false;
    }
    positions = new Array(ORBS.length);
  }

  // 只冻结当前光点，其余照常运行
  function refreshFrozen() {
    for (var i = 0; i < ORBS.length; i++) {
      ORBS[i].frozen = i === hoverIndex || i === openIndex;
    }
  }

  function layout() {
    var rect = canvas.getBoundingClientRect();
    w = Math.max(1, Math.round(rect.width));
    h = Math.max(1, Math.round(rect.height));
    dpr = Math.min(window.devicePixelRatio || 1, 2);
    canvas.width = Math.round(w * dpr);
    canvas.height = Math.round(h * dpr);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

    cx = w / 2;
    cy = h / 2;
    maxA = Math.min(w * 0.4, h * 0.44);
    R = Math.max(34, Math.min(Math.min(w, h) * 0.115, maxA * 0.3, 150));

    bgGrad = ctx.createRadialGradient(cx, cy * 0.92, 0, cx, cy, Math.max(w, h) * 0.92);
    bgGrad.addColorStop(0, "#0a1220");
    bgGrad.addColorStop(0.5, "#060a13");
    bgGrad.addColorStop(1, "#02040a");

    buildScene();

    layerSize = { bloom: R * 18, disk: R * 15.6, shadow: R * 2.6, photon: R * 2.9 };
    bloomLayer = createLayer(layerSize.bloom, paintBloom, 1500);
    diskLayer = createLayer(layerSize.disk, paintDisk, 1900);
    shadowLayer = createLayer(layerSize.shadow, paintShadow);
    photonLayer = createLayer(layerSize.photon, paintPhoton);

    layoutOrbits();
  }

  function drawStars(t) {
    var rot = t * 0.006;
    for (var i = 0; i < stars.length; i++) {
      var s = stars[i];
      var a = s.a + rot * s.drift;
      var x = cx + Math.cos(a) * s.r;
      var y = cy + Math.sin(a) * s.r * 0.92;
      var tw = 0.5 + 0.5 * Math.sin(t * 1.3 * s.tw + s.phase);
      ctx.beginPath();
      ctx.fillStyle = "rgba(204,219,255," + (0.42 * tw).toFixed(3) + ")";
      ctx.arc(x, y, s.size, 0, TAU);
      ctx.fill();
    }
  }

  function drawDust(t) {
    var rot = t * 0.02;
    for (var i = 0; i < dust.length; i++) {
      var d = dust[i];
      var a = d.a + rot;
      var x = cx + Math.cos(a) * d.r;
      var y = cy + Math.sin(a) * d.r * 0.86;
      var alpha = d.alpha * (0.7 + 0.3 * Math.sin(t * 1.1 + d.tw));
      if (alpha <= 0.005) continue;
      ctx.beginPath();
      ctx.fillStyle = "rgba(" + d.tint + "," + alpha.toFixed(3) + ")";
      ctx.arc(x, y, d.size, 0, TAU);
      ctx.fill();
    }
  }

  function drawSparks(t) {
    ctx.save();
    ctx.globalCompositeOperation = "lighter";
    for (var i = 0; i < sparks.length; i++) {
      var p = sparks[i];
      var a = p.a + t * p.speed;
      var r = p.r + Math.sin(t * 0.5 + p.phase) * p.wobble;
      var x = cx + Math.cos(a) * r;
      var y = cy + Math.sin(a) * r * 0.88;
      var alpha = p.alpha * (0.35 + 0.65 * (0.5 + 0.5 * Math.sin(t * p.tw + p.phase)));
      if (alpha <= 0.01) continue;
      var size = p.size * (0.8 + 0.3 * Math.sin(t * p.tw * 0.7 + p.phase));
      ctx.globalAlpha = Math.min(1, alpha);
      ctx.drawImage(p.sprite, x - size * 3, y - size * 3, size * 6, size * 6);
    }
    ctx.restore();
  }

  function drawBlackHole(t) {
    var spin = t * 0.09;
    var ds = layerSize.disk;
    var sd = layerSize.shadow;
    var pd = layerSize.photon;

    ctx.save();
    ctx.translate(cx, cy);
    // 只有黑色主体随悬停 / 膨胀放大，吸积盘保持原尺寸
    var k = (1 + 0.06 * holeHover) * (1 + (coverScale - 1) * expandState);

    // 外围暗红光晕
    ctx.globalCompositeOperation = "lighter";
    ctx.globalAlpha = 0.95;
    var b = layerSize.bloom;
    ctx.drawImage(bloomLayer, -b / 2, -b / 2, b, b);

    // 吸积盘：接近侧视的倾角，先从下往上铺满画面
    drawDiskLayers(spin);

    // 黑洞本体最后绘制，完全遮住盘面，中心不透光
    ctx.save();
    ctx.scale(k, k);
    ctx.globalCompositeOperation = "source-over";
    ctx.globalAlpha = 1;
    ctx.drawImage(shadowLayer, -sd / 2, -sd / 2, sd, sd);
    ctx.globalCompositeOperation = "lighter";
    ctx.drawImage(photonLayer, -pd / 2, -pd / 2, pd, pd);
    ctx.restore();

    ctx.restore();
  }

  // 吸积盘盘面（接近侧视，参考图里的薄盘）
  function drawDiskLayers(spin) {
    var ds = layerSize.disk;
    ctx.save();
    ctx.rotate(DISK_TILT);
    ctx.scale(1, DISK_SQUASH);
    ctx.rotate(spin);
    ctx.globalAlpha = 0.95;
    ctx.drawImage(diskLayer, -ds / 2, -ds / 2, ds, ds);
    ctx.restore();
  }

  function computePositions(t) {
    var cT = Math.cos(TILT);
    var sT = Math.sin(TILT);
    for (var i = 0; i < ORBS.length; i++) {
      var o = ORBS[i];
      var phase = o.phase + t * o.speed - o.lag;
      var x = o.orbitA * Math.cos(phase);
      var y = o.orbitA * ORBIT_RATIO * Math.sin(phase);
      positions[i] = {
        x: cx + x * cT - y * sT,
        y: cy + x * sT + y * cT,
        depth: Math.sin(phase)
      };
    }
  }

  function drawOrbDot(index, pos) {
    var behind = pos.depth < 0;
    var hovered = index === hoverIndex || index === openIndex;
    var scale = Math.max(0.85, Math.min(1.5, R / 96));
    var radius = (hovered ? 12 : 8) * scale;
    var alpha = behind ? 0.42 : 1;
    var sprite = sprites[index % sprites.length];

    ctx.save();
    ctx.globalCompositeOperation = "lighter";
    ctx.globalAlpha = alpha * (hovered ? 1 : 0.85);
    ctx.drawImage(sprite, pos.x - radius * 3, pos.y - radius * 3, radius * 6, radius * 6);
    ctx.globalAlpha = alpha;
    ctx.beginPath();
    ctx.fillStyle = "rgba(255,255,255,0.95)";
    ctx.arc(pos.x, pos.y, radius * 0.34, 0, TAU);
    ctx.fill();
    ctx.restore();

    var item = ORBS[index];
    item._x = pos.x;
    item._y = pos.y;
    // 扩大识别范围，移动中也能稳定命中
    item._hit = Math.max(42, radius * 3.4);
  }

  function render() {
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.fillStyle = bgGrad;
    ctx.fillRect(0, 0, w, h);

    var t = animTime;
    drawStars(t);
    drawDust(t);
    drawSparks(t);

    computePositions(t);

    var i;
    for (i = 0; i < ORBS.length; i++) {
      if (positions[i].depth < 0) drawOrbDot(i, positions[i]);
    }

    drawBlackHole(t);

    for (i = 0; i < ORBS.length; i++) {
      if (positions[i].depth >= 0) drawOrbDot(i, positions[i]);
    }

    syncLabels();
    canvas.style.cursor = hoverIndex >= 0 || hoveringHole ? "pointer" : "default";
  }

  function tick(now) {
    if (!lastTs) lastTs = now;
    var dt = Math.min(0.05, (now - lastTs) / 1000);
    lastTs = now;
    if (!reduceMotion) {
      animTime += dt;

      // 悬停黑洞时的轻微放大
      var targetHover = hoveringHole && expandState === 0 && !expanding ? 1 : 0;
      holeHover += (targetHover - holeHover) * Math.min(1, dt * 9);

      // 点击黑洞后的膨胀 / 收起
      if (expanding) {
        var p = (animTime - expandingStart) / 1;
        if (p >= 1) {
          p = 1;
          expanding = false;
          onExpanded();
        }
        expandState = easeInOut(p);
      } else if (collapsing) {
        var q = (animTime - collapseStart) / 0.6;
        if (q >= 1) {
          q = 1;
          collapsing = false;
          onCollapsed();
        }
        expandState = 1 - easeInOut(q);
      }

      // 被冻结的光点累积相位滞后，松开后加速追回原位
      for (var i = 0; i < ORBS.length; i++) {
        var o = ORBS[i];
        if (o.frozen) {
          o.lag = Math.min(o.lag + o.speed * dt, TAU * 0.75);
        } else if (o.lag > 0) {
          o.lag *= Math.exp(-5 * dt);
          if (o.lag < 0.0015) o.lag = 0;
        }
      }
    }
    render();
    rafId = requestAnimationFrame(tick);
  }

  function easeInOut(t) {
    return t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
  }

  function start() {
    if (rafId !== null) return;
    lastTs = 0;
    rafId = requestAnimationFrame(tick);
  }

  function stop() {
    if (rafId !== null) {
      cancelAnimationFrame(rafId);
      rafId = null;
    }
  }

  // 文字标签（DOM），始终显示，悬停放大
  var labelLayer = document.getElementById("orb-labels");

  function buildLabels() {
    if (!labelLayer) return;
    labelLayer.innerHTML = "";
    ORBS.forEach(function (item, index) {
      var el = document.createElement("button");
      el.type = "button";
      el.className = "orb-label";
      el.textContent = item.label;
      el.addEventListener("mouseenter", function () {
        hoverIndex = index;
        refreshFrozen();
        hoverOpen(index);
      });
      el.addEventListener("mouseleave", function () {
        if (hoverIndex === index) hoverIndex = -1;
        refreshFrozen();
        scheduleClose();
      });
      el.addEventListener("focus", function () {
        hoverIndex = index;
        refreshFrozen();
        hoverOpen(index);
      });
      el.addEventListener("blur", function () {
        if (hoverIndex === index) hoverIndex = -1;
        refreshFrozen();
        scheduleClose();
      });
      el.addEventListener("click", function () {
        pinOpen(index);
      });
      item._el = el;
      labelLayer.appendChild(el);
    });
  }

  function syncLabels() {
    if (!labelLayer) return;
    for (var i = 0; i < ORBS.length; i++) {
      var el = ORBS[i]._el;
      var p = positions[i];
      if (!el || !p) continue;
      var halfW = el.offsetWidth / 2;
      var x = Math.min(Math.max(p.x, halfW + 12), w - halfW - 12);
      var anchor = p.y > 78 ? "-160%" : "40%";
      el.style.transform = "translate3d(" + x.toFixed(1) + "px," + p.y.toFixed(1) + "px,0) translate(-50%," + anchor + ")";
      el.style.opacity = p.depth < 0 ? "0.55" : "1";
      if (i === hoverIndex || i === openIndex) el.classList.add("is-active");
      else el.classList.remove("is-active");
    }
  }

  // 详情卡片：贴在光点一侧，并用同色柔光连线相连
  var overlay = document.getElementById("info-overlay");
  var card = overlay ? overlay.querySelector(".info-card") : null;
  var linkPath = document.getElementById("info-link-path");
  var cardTitle = document.getElementById("info-title");
  var cardKicker = document.getElementById("info-kicker");
  var cardText = document.getElementById("info-text");
  var cardList = document.getElementById("info-list");
  var closeBtn = overlay ? overlay.querySelector(".info-close") : null;

  function placeCard(index) {
    if (!card) return;
    var item = ORBS[index];
    if (item._x == null) return;
    var pw = card.offsetWidth;
    var ph = card.offsetHeight;
    var narrow = w < 760;
    var left, top;

    if (narrow) {
      left = Math.min(Math.max(w / 2 - pw / 2, 14), w - pw - 14);
      top = item._y - ph - 46;
      if (top < 76) top = Math.min(item._y + 46, h - ph - 18);
      top = Math.max(top, 76);
    } else {
      var toRight = item._x + 70 + pw <= w - 20;
      left = toRight ? item._x + 70 : item._x - 70 - pw;
      top = Math.min(Math.max(item._y - ph * 0.45, 76), h - ph - 20);
    }

    card.style.left = left.toFixed(1) + "px";
    card.style.top = top.toFixed(1) + "px";

    if (linkPath) {
      var x1 = item._x;
      var y1 = item._y;
      var x2 = left > item._x ? left : left + pw;
      var y2 = Math.min(Math.max(item._y, top + 26), top + ph - 26);
      var midX = (x1 + x2) / 2;
      linkPath.setAttribute(
        "d",
        "M " + x1.toFixed(1) + " " + y1.toFixed(1) +
          " C " + midX.toFixed(1) + " " + y1.toFixed(1) + ", " +
          midX.toFixed(1) + " " + y2.toFixed(1) + ", " +
          x2.toFixed(1) + " " + y2.toFixed(1)
      );
    }
  }

  function openInfo(item) {
    if (!overlay || !card) return;
    var index = ORBS.indexOf(item);
    var rgb = ORB_COLORS[index % ORB_COLORS.length];

    card.style.setProperty("--orb-color", "rgb(" + rgb + ")");
    card.style.setProperty("--orb-soft", "rgba(" + rgb + ",0.4)");
    card.style.setProperty("--orb-glow", "rgba(" + rgb + ",0.22)");
    if (linkPath) {
      linkPath.style.stroke = "rgba(" + rgb + ",0.75)";
      linkPath.style.color = "rgba(" + rgb + ",0.75)";
    }

    cardKicker.textContent = item.kicker;
    cardTitle.textContent = item.title;
    cardText.textContent = item.text;
    cardList.innerHTML = "";
    item.points.forEach(function (p) {
      var li = document.createElement("li");
      li.textContent = p;
      cardList.appendChild(li);
    });

    openIndex = index;
    refreshFrozen();
    overlay.classList.add("is-open");
    overlay.setAttribute("aria-hidden", "false");
    placeCard(index);
    if (closeBtn) closeBtn.focus();
  }

  function closeInfo() {
    clearCloseTimer();
    if (!overlay) return;
    overlay.classList.remove("is-open");
    overlay.setAttribute("aria-hidden", "true");
    openIndex = -1;
    pinnedIndex = -1;
    refreshFrozen();
  }

  function clearCloseTimer() {
    if (closeTimer) {
      clearTimeout(closeTimer);
      closeTimer = null;
    }
  }

  // 悬停预览：离开后延时关闭，留出移向卡片的时间
  function scheduleClose() {
    if (pinnedIndex >= 0) return;
    clearCloseTimer();
    closeTimer = setTimeout(function () {
      closeTimer = null;
      if (pinnedIndex < 0) closeInfo();
    }, 260);
  }

  function hoverOpen(index) {
    clearCloseTimer();
    if (pinnedIndex >= 0) return;
    if (openIndex !== index) openInfo(ORBS[index]);
  }

  // 点击固定：卡片一直显示到点击别处
  function pinOpen(index) {
    clearCloseTimer();
    pinnedIndex = index;
    openInfo(ORBS[index]);
    suppressOutside = true;
    setTimeout(function () {
      suppressOutside = false;
    }, 0);
  }

  if (overlay) {
    if (closeBtn) closeBtn.addEventListener("click", closeInfo);
    if (card) {
      card.addEventListener("mouseenter", clearCloseTimer);
      card.addEventListener("mouseleave", scheduleClose);
    }
    document.addEventListener("keydown", function (event) {
      if (event.key === "Escape" && overlay.classList.contains("is-open")) closeInfo();
    });
    document.addEventListener("click", function (event) {
      if (suppressOutside || openIndex < 0) return;
      if (event.target.closest(".info-card") || event.target.closest(".orb-label")) return;
      if (event.target === canvas) return;
      closeInfo();
    });
  }

  // 点击黑洞：膨胀覆盖屏幕后展示关于内容
  var aboutOverlay = document.getElementById("about-overlay");
  var aboutBody = document.getElementById("about-body");
  var aboutClose = aboutOverlay ? aboutOverlay.querySelector(".about-close") : null;
  var aboutBack = aboutOverlay ? aboutOverlay.querySelector(".about-back") : null;
  var aboutLoaded = false;

  // 简介内容：由 data/content.json 的 profile 渲染（后台可改）
  var DEFAULT_PROFILE = {
    name: "BigRiver",
    identity: "大二学生 · 计算机科学与技术",
    location: "江西南昌",
    hobby: "羽毛球",
    github: "https://github.com/BigRiver-Teacher",
    bio: [
      "我是 BigRiver，计算机科学与技术专业的大二学生，现居江西南昌。平时用 HTML / CSS 打底，用 Vue 2、Vue 3 做页面，也在补 TypeScript 和 uni-app 的部分。",
      "最花心思的是页面美化：布局、配色、间距和交互细节，希望把界面做得干净、舒服。这个博客用来记录学习过程中做过的页面，以及踩过的坑。"
    ],
    skills: ["语言：HTML、CSS、JavaScript、TypeScript", "框架：Vue 2、Vue 3", "数据交互：Ajax", "跨端：uni-app", "擅长：前端页面美化"]
  };

  function esc(str) {
    return String(str == null ? "" : str).replace(/[&<>"]/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c];
    });
  }

  function renderAbout() {
    if (!aboutBody) return;
    var p = (SITE && SITE.profile) || DEFAULT_PROFILE;
    var h = '<div class="about"><h1>简介</h1>';
    (p.bio || []).forEach(function (t) {
      h += "<p>" + esc(t) + "</p>";
    });
    h += '<div class="card"><h2>技能与方向</h2><ul>';
    (p.skills || []).forEach(function (t) {
      h += "<li>" + esc(t) + "</li>";
    });
    h += "</ul></div>";

    h += '<div class="card"><h2>关于我</h2><ul>';
    if (p.name) h += "<li>称呼：" + esc(p.name) + "</li>";
    if (p.identity) h += "<li>身份：" + esc(p.identity) + "</li>";
    if (p.location) h += "<li>所在地：" + esc(p.location) + "</li>";
    if (p.hobby) h += "<li>爱好：" + esc(p.hobby) + "</li>";
    h += "</ul></div>";

    if (p.github) {
      h += '<div class="card"><h2>联系我</h2><ul><li>GitHub：<a href="' +
        esc(p.github) + '" target="_blank" rel="noopener">' +
        esc(p.github.replace(/^https?:\/\//, "")) + "</a></li></ul></div>";
    }
    h += '<p class="admin-entry"><a href="admin.html">后台入口</a></p>';
    aboutBody.innerHTML = h + "</div>";
  }

  function startExpand() {
    if (expanding || expandState > 0) return;
    closeInfo();
    hoveringHole = false;
    if (labelLayer) labelLayer.classList.add("is-hidden");
    coverScale = (Math.hypot(w, h) / 2 + 90) / R;
    if (reduceMotion) {
      expandState = 1;
      onExpanded();
      return;
    }
    expandingStart = animTime;
    expanding = true;
  }

  function onExpanded() {
    renderAbout();
    if (aboutOverlay) {
      aboutOverlay.classList.add("is-open");
      aboutOverlay.setAttribute("aria-hidden", "false");
    }
    document.body.classList.add("is-locked");
    stop();
  }

  function closeAbout() {
    if (aboutOverlay) {
      aboutOverlay.classList.remove("is-open");
      aboutOverlay.setAttribute("aria-hidden", "true");
    }
    document.body.classList.remove("is-locked");
    start();
    holeHover = 0;
    if (reduceMotion) {
      expandState = 0;
      onCollapsed();
      return;
    }
    collapsing = true;
    collapseStart = animTime;
  }

  function onCollapsed() {
    expandState = 0;
    if (labelLayer) labelLayer.classList.remove("is-hidden");
  }

  if (aboutOverlay) {
    if (aboutClose) aboutClose.addEventListener("click", closeAbout);
    if (aboutBack) aboutBack.addEventListener("click", closeAbout);
    document.addEventListener("keydown", function (event) {
      if (event.key === "Escape" && aboutOverlay.classList.contains("is-open")) closeAbout();
    });
  }

  var navAbout = document.getElementById("nav-about");
  if (navAbout) {
    navAbout.addEventListener("click", function (event) {
      event.preventDefault();
      startExpand();
    });
  }

  function hitTest(x, y) {
    var best = -1;
    var bestDist = Infinity;
    for (var i = 0; i < ORBS.length; i++) {
      var item = ORBS[i];
      if (item._x == null) continue;
      var dx = x - item._x;
      var dy = y - item._y;
      var d2 = dx * dx + dy * dy;
      if (d2 <= item._hit * item._hit && d2 < bestDist) {
        bestDist = d2;
        best = i;
      }
    }
    return best;
  }

  canvas.addEventListener("mousemove", function (event) {
    var rect = canvas.getBoundingClientRect();
    var x = event.clientX - rect.left;
    var y = event.clientY - rect.top;
    var hit = hitTest(x, y);
    hoveringHole = expandState === 0 && Math.hypot(x - cx, y - cy) < R * 1.02;
    if (hit !== hoverIndex) {
      hoverIndex = hit;
      refreshFrozen();
      if (hit >= 0) hoverOpen(hit);
      else scheduleClose();
      render();
    }
  });

  canvas.addEventListener("mouseleave", function () {
    hoveringHole = false;
    if (hoverIndex !== -1) {
      hoverIndex = -1;
      refreshFrozen();
      scheduleClose();
      render();
    }
  });

  canvas.addEventListener("click", function (event) {
    var rect = canvas.getBoundingClientRect();
    var x = event.clientX - rect.left;
    var y = event.clientY - rect.top;
    var hit = hitTest(x, y);
    if (hit >= 0) {
      hoverIndex = hit;
      refreshFrozen();
      pinOpen(hit);
    } else if (Math.hypot(x - cx, y - cy) < R * 1.02) {
      startExpand();
    } else {
      closeInfo();
    }
  });

  var resizeTimer = null;
  window.addEventListener("resize", function () {
    clearTimeout(resizeTimer);
    resizeTimer = setTimeout(function () {
      layout();
      render();
    }, 160);
  });

  document.addEventListener("visibilitychange", function () {
    if (document.hidden) stop();
    else start();
  });

  function boot() {
    buildSprites();
    buildLabels();
    layout();
    render();
    start();
    loadContent();
  }

  // 读取后台维护的内容；失败时沿用内置数据
  function loadContent() {
    fetch("data/content.json?v=" + Date.now())
      .then(function (r) {
        return r.json();
      })
      .then(function (data) {
        if (!data || !data.orbs || !data.orbs.length) return;
        SITE = data;
        ORBS = data.orbs;
        buildLabels();
        layoutOrbits();
        syncLabels();
        render();
      })
      .catch(function () {});
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", boot);
  } else {
    boot();
  }
})();

(() => {
  const isEnglish = document.documentElement.lang === 'en';
  const headerBar = document.getElementById('headerBar');

  const onScroll = () => {
    headerBar?.classList.toggle('is-scrolled', window.scrollY > 8);
  };
  onScroll();
  window.addEventListener('scroll', onScroll, { passive: true });

  // Subtle star field in the hero with offscreen + hidden-tab RAF pausing.
  const canvas = document.getElementById('heroCanvas');
  if (canvas && canvas.getContext) {
    const ctx = canvas.getContext('2d');
    const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    let width = 0;
    let height = 0;
    let dpr = 1;
    let stars = [];
    let rafId = 0;
    let inView = true;

    const makeStars = () => {
      const count = Math.min(110, Math.round((width * height) / 14500));
      stars = Array.from({ length: count }, () => ({
        x: Math.random() * width,
        y: Math.random() * height,
        r: Math.random() * 1.1 + 0.3,
        v: Math.random() * 0.08 + 0.02,
        o: Math.random() * 0.35 + 0.08,
      }));
    };
    const resize = () => {
      dpr = Math.min(window.devicePixelRatio || 1, 2);
      width = canvas.clientWidth;
      height = canvas.clientHeight;
      canvas.width = Math.round(width * dpr);
      canvas.height = Math.round(height * dpr);
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      makeStars();
      draw();
    };
    const draw = () => {
      ctx.clearRect(0, 0, width, height);
      for (const s of stars) {
        ctx.beginPath();
        ctx.arc(s.x, s.y, s.r, 0, Math.PI * 2);
        ctx.fillStyle = `rgba(255,255,255,${s.o})`;
        ctx.fill();
      }
    };
    const tick = () => {
      rafId = 0;
      if (!inView || document.hidden || reduce) return;
      for (const s of stars) {
        s.y += s.v;
        if (s.y > height + 2) {
          s.y = -2;
          s.x = Math.random() * width;
        }
      }
      draw();
      rafId = requestAnimationFrame(tick);
    };
    const syncRun = () => {
      if (reduce) {
        draw();
        return;
      }
      if (inView && !document.hidden) {
        if (!rafId) rafId = requestAnimationFrame(tick);
      } else if (rafId) {
        cancelAnimationFrame(rafId);
        rafId = 0;
      }
    };

    resize();
    window.addEventListener('resize', resize);
    if ('IntersectionObserver' in window) {
      const heroObserver = new IntersectionObserver(
        (entries) => {
          for (const entry of entries) inView = entry.isIntersecting;
          syncRun();
        },
        { threshold: 0.01 },
      );
      heroObserver.observe(canvas);
    }
    document.addEventListener('visibilitychange', syncRun);
    syncRun();
  }

  // Gentle entrance for key blocks.
  if ('IntersectionObserver' in window) {
    const targets = document.querySelectorAll(
      '.hero-head, .hero-preview, .section-heading, .mode-card, .showcase-card, .os-card, .matrix-wrap, .join-inner',
    );
    targets.forEach((el) => el.classList.add('reveal'));
    const io = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (entry.isIntersecting) {
            entry.target.classList.add('in');
            io.unobserve(entry.target);
          }
        }
      },
      { threshold: 0.08, rootMargin: '0px 0px -5% 0px' },
    );
    targets.forEach((el) => io.observe(el));
  }

  // Mobile menu (direct child of body so backdrop covers entire viewport cleanly).
  const menu = document.getElementById('mobileMenu');
  const menuToggle = document.getElementById('menuToggle');
  const menuClose = document.getElementById('menuClose');
  const setMenu = (open) => {
    if (!menu) return;
    menu.classList.toggle('is-open', open);
    menu.setAttribute('aria-hidden', String(!open));
    menuToggle?.setAttribute('aria-expanded', String(open));
    document.body.style.overflow = open ? 'hidden' : '';
  };
  menuToggle?.addEventListener('click', () => setMenu(true));
  menuClose?.addEventListener('click', () => setMenu(false));
  menu?.querySelectorAll('a').forEach((a) => a.addEventListener('click', () => setMenu(false)));
  document.addEventListener('keydown', (event) => {
    if (event.key === 'Escape') setMenu(false);
  });

  // Language switch: Chinese lives at /, English at /en.html.
  document.querySelectorAll('[data-locale]').forEach((button) => {
    button.addEventListener('click', () => {
      const locale = button.getAttribute('data-locale');
      if (locale === 'en') window.location.href = './en.html';
      else window.location.href = './';
    });
  });

  // Copy interconnect plugin install command (locale-aware).
  const copyInstall = document.getElementById('copyInstallCmd');
  const installCmd = document.getElementById('pluginInstallCmd');
  copyInstall?.addEventListener('click', async () => {
    const value = installCmd?.textContent?.trim() || '';
    const original = copyInstall.textContent;
    const copiedText = isEnglish ? 'Copied' : '已复制';
    const failedText = isEnglish ? 'Failed' : '复制失败';
    try {
      if (navigator.clipboard && navigator.clipboard.writeText) {
        await navigator.clipboard.writeText(value);
      } else {
        const ta = document.createElement('textarea');
        ta.value = value;
        ta.setAttribute('readonly', '');
        ta.style.position = 'fixed';
        ta.style.opacity = '0';
        document.body.appendChild(ta);
        ta.select();
        document.execCommand('copy');
        ta.remove();
      }
      copyInstall.textContent = copiedText;
    } catch {
      copyInstall.textContent = failedText;
    }
    setTimeout(() => {
      copyInstall.textContent = original;
    }, 1600);
  });

  // Interactive Apple Liquid Glass showcase Light / Dark toggle.
  const showcaseFrame = document.getElementById('lgShowcaseFrame');
  const showcaseButtons = Array.from(document.querySelectorAll('[data-showcase-theme]'));
  if (showcaseFrame && showcaseButtons.length) {
    showcaseButtons.forEach((btn) => {
      btn.addEventListener('click', () => {
        const mode = btn.getAttribute('data-showcase-theme') === 'light' ? 'light' : 'dark';
        showcaseFrame.setAttribute('data-active-theme', mode);
        showcaseButtons.forEach((other) => {
          const active = other === btn;
          other.classList.toggle('is-active', active);
          other.setAttribute('aria-selected', String(active));
        });
      });
    });
  }

  // Join section particle field with offscreen + hidden-tab RAF pausing.
  const joinCanvas = document.getElementById('joinCanvas');
  const joinSection = joinCanvas ? joinCanvas.closest('.join') : null;
  if (joinCanvas && joinSection && joinCanvas.getContext) {
    const jctx = joinCanvas.getContext('2d');
    const jReduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    let jw = 0;
    let jh = 0;
    let jdpr = 1;
    let pts = [];
    let gather = 0;
    let jRafId = 0;
    let jInView = false;

    const makePoints = () => {
      const n = Math.min(140, Math.max(70, Math.round((jw * jh) / 9500)));
      const cx = jw * 0.5;
      const cy = jh * 0.46;
      const ringRadius = Math.min(jw * 0.23, jh * 0.38);
      pts = Array.from({ length: n }, () => {
        const angle = Math.random() * Math.PI * 2;
        const radius = ringRadius * Math.sqrt(Math.random()) * (0.92 + Math.random() * 0.08);
        const clusterX = cx + Math.cos(angle) * radius;
        const clusterY = cy + Math.sin(angle) * radius;
        const outAng = Math.random() * Math.PI * 2;
        const outDist = (0.35 + Math.random() * 0.55) * Math.max(jw, jh) * 0.62;
        return {
          clusterX,
          clusterY,
          scatterX: cx + Math.cos(outAng) * outDist,
          scatterY: cy + Math.sin(outAng) * outDist * 0.55,
          x: 0,
          y: 0,
          r: Math.random() * 1.1 + 0.35,
          a: Math.random() * 0.45 + 0.12,
          phase: Math.random() * Math.PI * 2,
          drift: Math.random() * 2.4 + 0.8,
          speed: Math.random() * 0.0005 + 0.0002,
          ix: 0,
          iy: 0,
          ivx: 0,
          ivy: 0,
        };
      });
    };

    const jresize = () => {
      jdpr = Math.min(window.devicePixelRatio || 1, 2);
      jw = joinCanvas.clientWidth;
      jh = joinCanvas.clientHeight;
      joinCanvas.width = Math.round(jw * jdpr);
      joinCanvas.height = Math.round(jh * jdpr);
      jctx.setTransform(jdpr, 0, 0, jdpr, 0, 0);
      makePoints();
      jdraw(0);
    };

    const scrollGather = () => {
      const rect = joinSection.getBoundingClientRect();
      const vh = window.innerHeight || 1;
      const center = rect.top + rect.height * 0.5;
      const distance = Math.abs(center - vh * 0.5);
      const raw = Math.max(0, Math.min(1, 1 - distance / (vh * 0.85)));
      return raw * raw * (3 - 2 * raw);
    };

    const jdraw = (t = 0) => {
      jctx.clearRect(0, 0, jw, jh);
      const target = scrollGather();
      gather += (target - gather) * (jReduce ? 1 : 0.07);

      for (const p of pts) {
        const wobble = jReduce ? 0 : Math.sin(t * p.speed + p.phase) * p.drift;
        p.x = p.scatterX + (p.clusterX - p.scatterX) * gather + wobble;
        p.y = p.scatterY + (p.clusterY - p.scatterY) * gather + wobble;
        p.ix += p.ivx;
        p.iy += p.ivy;
        p.ivx *= 0.94;
        p.ivy *= 0.94;
        p.ix *= 0.975;
        p.iy *= 0.975;
        p.x += p.ix;
        p.y += p.iy;
      }

      for (const p of pts) {
        jctx.beginPath();
        jctx.arc(p.x, p.y, p.r, 0, Math.PI * 2);
        jctx.fillStyle = `rgba(205,222,255,${p.a * (0.55 + gather * 0.45)})`;
        jctx.fill();
      }
    };

    const jtick = (t) => {
      jRafId = 0;
      if (!jInView || document.hidden || jReduce) return;
      jdraw(t || 0);
      jRafId = requestAnimationFrame(jtick);
    };

    const syncJoin = () => {
      if (jReduce) {
        jdraw(0);
        return;
      }
      if (jInView && !document.hidden) {
        if (!jRafId) jRafId = requestAnimationFrame(jtick);
      } else if (jRafId) {
        cancelAnimationFrame(jRafId);
        jRafId = 0;
      }
    };

    jresize();
    window.addEventListener('resize', jresize);

    if (!jReduce) {
      joinSection.addEventListener('pointerdown', (event) => {
        if (event.target.closest('a, button, input, select, textarea')) return;
        const rect = joinCanvas.getBoundingClientRect();
        const cx = event.clientX - rect.left;
        const cy = event.clientY - rect.top;
        for (const p of pts) {
          let dx = p.x - cx;
          let dy = p.y - cy;
          if (dx === 0 && dy === 0) {
            dx = Math.random() - 0.5;
            dy = Math.random() - 0.5;
          }
          const dist = Math.hypot(dx, dy) || 1;
          const force = (Math.max(0, 240 - dist) / 240) * 55;
          p.ivx += (dx / dist) * force;
          p.ivy += (dy / dist) * force;
        }
      });
    }

    if ('IntersectionObserver' in window) {
      const joinObserver = new IntersectionObserver(
        (entries) => {
          for (const entry of entries) jInView = entry.isIntersecting;
          syncJoin();
        },
        { rootMargin: '200px 0px', threshold: 0.01 },
      );
      joinObserver.observe(joinSection);
    } else {
      jInView = true;
    }
    document.addEventListener('visibilitychange', syncJoin);
    syncJoin();
  }

  // Bento capability cards: scroll entrance, play/pause via data-running,
  // rotating desktop-relay scenarios, and interactive Starlight state loop.
  const bentoCards = Array.from(document.querySelectorAll('[data-bento-card]'));
  if (bentoCards.length) {
    const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
    const pauseLabel = isEnglish ? 'Pause demo' : '暂停演示';
    const playLabel = isEnglish ? 'Resume demo' : '继续演示';

    const workflowScenarios = isEnglish
      ? [
          {
            prompt: "Turn last week's commits into a weekly report and sync to phone.",
            stepTitle: 'Desktop asks to confirm',
            stepSub: '· Write report & sync to phone',
            json: '{\n  <span class="k">"workspace"</span>: <span class="s">"Default workspace"</span>,\n  <span class="k">"action"</span>: <span class="v">"confirm_write"</span>,\n  <span class="k">"target"</span>: <span class="s">"weekly-report.md"</span>,\n  <span class="k">"relay"</span>: <span class="s">"LAN / Account Relay"</span>\n}',
            r1: 'LAN direct · 12ms',
            r2: 'iPhone · DSHarness Go',
            r3: 'Approved · Live sync',
            doneCopy: 'Confirmed on phone. Desktop is generating the report with live sync.',
            cardTitle: 'weekly-report.md',
            cardSub: 'Default workspace · 3/3 synced',
            cardBtn: 'Open',
          },
          {
            prompt: 'Package the new Liquid Glass theme plugin and push it to my phone.',
            stepTitle: 'Desktop asks to confirm',
            stepSub: '· Export declarative plugin bundle',
            json: '{\n  <span class="k">"workspace"</span>: <span class="s">"DSH Plugins"</span>,\n  <span class="k">"action"</span>: <span class="v">"export_plugin"</span>,\n  <span class="k">"file"</span>: <span class="s">"ocean-glass.dshgo.json"</span>,\n  <span class="k">"relay"</span>: <span class="s">"Account Relay"</span>\n}',
            r1: 'Encrypted account relay',
            r2: 'Android · DSHarness Go',
            r3: 'Approved · Delivered',
            doneCopy: 'Bundle synced via the bridge plugin — ready to preview inside Plugins.',
            cardTitle: 'ocean-glass.dshgo.json',
            cardSub: 'DSH Plugins · Delivered to phone',
            cardBtn: 'Preview',
          },
        ]
      : [
          {
            prompt: '把上周项目提交记录整理成周报，同步到手机查看。',
            stepTitle: '桌面端请求确认',
            stepSub: '· 写入周报并同步到手机',
            json: '{\n  <span class="k">"workspace"</span>: <span class="s">"默认工作区"</span>,\n  <span class="k">"action"</span>: <span class="v">"confirm_write"</span>,\n  <span class="k">"target"</span>: <span class="s">"上周项目周报.md"</span>,\n  <span class="k">"relay"</span>: <span class="s">"LAN / 同账号中继"</span>\n}',
            r1: '局域网直连 · 12ms',
            r2: 'iPhone · DSHarness Go',
            r3: '已确认 · 实时同步中',
            doneCopy: '手机已确认，桌面端继续生成周报并实时同步任务进度。',
            cardTitle: '上周项目周报.md',
            cardSub: '默认工作区 · 3/3 已同步',
            cardBtn: '查看',
          },
          {
            prompt: '把刚写的液态玻璃主题打包成插件，发到手机预览。',
            stepTitle: '桌面端请求确认',
            stepSub: '· 导出声明式插件 JSON',
            json: '{\n  <span class="k">"workspace"</span>: <span class="s">"DSH 插件开发"</span>,\n  <span class="k">"action"</span>: <span class="v">"export_plugin"</span>,\n  <span class="k">"file"</span>: <span class="s">"ocean-glass.dshgo.json"</span>,\n  <span class="k">"relay"</span>: <span class="s">"同账号加密中继"</span>\n}',
            r1: '同账号加密中继',
            r2: 'Android · DSHarness Go',
            r3: '已确认 · 已送达手机',
            doneCopy: '已通过互联插件同步至手机，可直接在插件页安全预览并安装。',
            cardTitle: 'ocean-glass.dshgo.json',
            cardSub: 'DSH 插件开发 · 已送达',
            cardBtn: '打开',
          },
        ];

    const starlightTiers = isEnglish
      ? [
          { label: 'Starlight · Off', telemetry: 'Instant reply · 0 reasoning tokens' },
          { label: 'Starlight · Low', telemetry: 'Thinking budget 2k · Fast turnaround' },
          { label: 'Starlight · Medium', telemetry: 'Thinking budget 8k · Balanced' },
          { label: 'Starlight · High', telemetry: 'Thinking budget 24k · Deep engineering' },
          { label: 'Starlight · Ultra', telemetry: 'Thinking budget 64k · Turbo Starlight' },
        ]
      : [
          { label: '星光推理 · 关闭', telemetry: '极速直出 · 0 思考消耗' },
          { label: '星光推理 · 低', telemetry: '思考预算 2k · 轻快响应' },
          { label: '星光推理 · 中', telemetry: '思考预算 8k · 日常均衡' },
          { label: '星光推理 · 高', telemetry: '思考预算 24k · 深度工程' },
          { label: '星光推理 · Ultra', telemetry: '思考预算 64k · 星光全开' },
        ];
    const starlightProviders = [
      { model: 'deepseek-v4.1' },
      { model: 'gpt-5.2' },
      { model: 'claude-sonnet-4' },
      { model: 'custom-relay/v1' },
    ];

    bentoCards.forEach((card) => {
      const toggle = card.querySelector('[data-bento-toggle]');
      const stage = card.querySelector('[data-bento-stage]');
      let visible = false;
      let revealed = false;
      let userPaused = false;
      let starlightTimer = 0;
      let starlightHovered = false;

      const isStarlight = card.hasAttribute('data-starlight-card');
      const starlightSeq = [
        { tier: 1, prov: 0 },
        { tier: 2, prov: 1 },
        { tier: 3, prov: 2 },
        { tier: 4, prov: 0 },
      ];
      let starlightIdx = 3;
      let currentTier = 4;
      let currentProv = 0;

      const applyStarlight = (tier, prov) => {
        if (!stage) return;
        currentTier = tier;
        currentProv = prov;
        stage.setAttribute('data-tier', String(tier));
        const tierLabel = stage.querySelector('[data-bs="tierLabel"]');
        const modelId = stage.querySelector('[data-bs="modelId"]');
        const telemetry = stage.querySelector('[data-bs="telemetry"]');
        if (tierLabel) tierLabel.textContent = starlightTiers[tier].label;
        if (telemetry) telemetry.textContent = starlightTiers[tier].telemetry;
        if (modelId) modelId.textContent = starlightProviders[prov].model;
        stage.querySelectorAll('[data-bs-tier]').forEach((btn) => {
          btn.classList.toggle('is-active', Number(btn.getAttribute('data-bs-tier')) === tier);
        });
        stage.querySelectorAll('[data-bs-prov]').forEach((btn) => {
          btn.classList.toggle('is-on', Number(btn.getAttribute('data-bs-prov')) === prov);
        });
      };

      const stopStarlightTimer = () => {
        if (starlightTimer) {
          clearInterval(starlightTimer);
          starlightTimer = 0;
        }
      };

      const syncStarlightTimer = (running) => {
        if (!isStarlight) return;
        if (running && !starlightHovered) {
          if (!starlightTimer) {
            starlightTimer = window.setInterval(() => {
              starlightIdx = (starlightIdx + 1) % starlightSeq.length;
              const next = starlightSeq[starlightIdx];
              applyStarlight(next.tier, next.prov);
            }, 2800);
          }
        } else {
          stopStarlightTimer();
        }
      };

      if (isStarlight && stage) {
        applyStarlight(currentTier, currentProv);
        stage.addEventListener('pointerenter', () => {
          starlightHovered = true;
          stopStarlightTimer();
        });
        stage.addEventListener('pointerleave', () => {
          starlightHovered = false;
          sync();
        });
        stage.querySelectorAll('[data-bs-tier]').forEach((btn) => {
          btn.addEventListener('click', () => {
            applyStarlight(Number(btn.getAttribute('data-bs-tier')), currentProv);
          });
        });
        stage.querySelectorAll('[data-bs-prov]').forEach((btn) => {
          btn.addEventListener('click', () => {
            applyStarlight(currentTier, Number(btn.getAttribute('data-bs-prov')));
          });
        });
      }

      if (card.hasAttribute('data-workflow-card') && stage) {
        let scenarioIdx = 0;
        const promptEl = stage.querySelector('.bw-prompt');
        const applyScenario = (s) => {
          const setText = (key, val) => {
            const el = stage.querySelector(`[data-bw="${key}"]`);
            if (el) el.textContent = val;
          };
          setText('prompt', s.prompt);
          setText('stepTitle', s.stepTitle);
          setText('stepSub', s.stepSub);
          setText('r1', s.r1);
          setText('r2', s.r2);
          setText('r3', s.r3);
          setText('doneCopy', s.doneCopy);
          setText('cardTitle', s.cardTitle);
          setText('cardSub', s.cardSub);
          setText('cardBtn', s.cardBtn);
          const jsonEl = stage.querySelector('[data-bw="json"]');
          if (jsonEl) jsonEl.innerHTML = s.json;
        };
        promptEl?.addEventListener('animationiteration', () => {
          scenarioIdx = (scenarioIdx + 1) % workflowScenarios.length;
          applyScenario(workflowScenarios[scenarioIdx]);
        });
      }

      const sync = () => {
        if (visible || reduceMotion.matches) revealed = true;
        card.classList.toggle('is-inview', revealed);
        const running = visible && !userPaused && !reduceMotion.matches && !document.hidden;
        if (stage) stage.setAttribute('data-running', String(running));
        card.classList.toggle('is-paused', userPaused || reduceMotion.matches);
        if (toggle) {
          toggle.setAttribute('aria-label', userPaused ? playLabel : pauseLabel);
          toggle.setAttribute('aria-pressed', String(userPaused));
        }
        syncStarlightTimer(running);
      };

      if ('IntersectionObserver' in window) {
        const observer = new IntersectionObserver(
          (entries) => {
            for (const entry of entries) visible = entry.isIntersecting;
            sync();
          },
          { threshold: 0.08 },
        );
        observer.observe(card);
      } else {
        visible = true;
      }

      toggle?.addEventListener('click', () => {
        userPaused = !userPaused;
        sync();
      });
      reduceMotion.addEventListener('change', sync);
      document.addEventListener('visibilitychange', sync);
      sync();
    });
  }
})();

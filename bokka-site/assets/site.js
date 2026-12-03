(() => {
  const sec = document.getElementById("planos");
  if (!sec) return;
  const bts = [...sec.querySelectorAll(".s-ciclo button")], aviso = sec.querySelector(".s-ciclo-aviso");
  const areas = [...sec.querySelectorAll(".s-planos-grade .s-anual-area")];
  const reduz = matchMedia("(prefers-reduced-motion: reduce)");
  const num = (s) => parseFloat(s.replace(/\./g, "").replace(",", "."));
  const fmt = (n) => n.toFixed(2).replace(".", ",");
  const html = (s) => s.replace(",", "<span class=\"s-virg\">,</span>");
  let atual = sec.dataset.ciclo;
  const aplica = (v) => {
    if (atual === v) return;
    atual = v;
    const anima = !!window.gsap && !reduz.matches;
    bts.forEach((b) => b.setAttribute("aria-pressed", String(b.dataset.ciclo === v)));
    aviso.textContent = v === "anual" ? "Mostrando os preços do plano anual, pago à vista uma vez por ano." : "Mostrando os preços do plano mensal.";
    sec.querySelectorAll(".s-valor[data-mensal]").forEach((el) => {
      if (el._tw) el._tw.kill();
      if (!anima) {
        el.innerHTML = html(el.dataset[v]);
        return;
      }
      const o = { n: num(el.textContent) };
      el._tw = gsap.to(o, {
        n: num(el.dataset[v]),
        duration: .55,
        ease: "power3.out",
        onUpdate: () => {
          el.innerHTML = html(fmt(o.n));
        },
        onComplete: () => {
          el.innerHTML = html(el.dataset[v]);
        }
      });
    });
    if (!anima) {
      sec.dataset.ciclo = v;
      return;
    }
    gsap.killTweensOf(areas);
    if (v === "anual") {
      const de = sec.dataset.ciclo === "anual" ? areas.map((a) => a.getBoundingClientRect().height) : areas.map(() => 0);
      gsap.set(areas, { clearProps: "all" });
      sec.dataset.ciclo = "anual";
      const ate = areas.map((a) => a.getBoundingClientRect().height);
      gsap.fromTo(areas, {
        height: (i) => de[i],
        minHeight: 0,
        marginBottom: 16,
        opacity: 0,
        overflow: "hidden"
      }, {
        height: (i) => ate[i],
        marginBottom: 20,
        opacity: 1,
        duration: .45,
        ease: "power3.out",
        clearProps: "all"
      });
    } else {
      gsap.set(areas, {
        overflow: "hidden",
        height: (i, a) => a.getBoundingClientRect().height,
        minHeight: 0
      });
      gsap.to(areas, {
        height: 0,
        marginBottom: 16,
        opacity: 0,
        duration: .32,
        ease: "power2.inOut",
        onComplete: () => {
          sec.dataset.ciclo = "mensal";
          gsap.set(areas, { clearProps: "all" });
        }
      });
    }
  };
  bts.forEach((b) => b.addEventListener("click", () => aplica(b.dataset.ciclo)));
})();
(() => {
  const reduz = matchMedia("(prefers-reduced-motion: reduce)");
  document.querySelectorAll(".s-faq-item").forEach((d) => {
    const s = d.querySelector("summary"), r = d.querySelector("summary + *");
    if (!s || !r) return;
    s.addEventListener("click", (e) => {
      if (!window.gsap || reduz.matches) return;
      e.preventDefault();
      gsap.killTweensOf(r);
      const abrir = !d.open || d.classList.contains("fechando");
      if (abrir) {
        const de = d.classList.contains("fechando") ? r.getBoundingClientRect().height : 0;
        d.classList.remove("fechando");
        gsap.set(r, { clearProps: "all" });
        d.open = true;
        const ate = r.getBoundingClientRect().height;
        gsap.fromTo(r, {
          height: de,
          opacity: de ? 1 : 0,
          overflow: "hidden"
        }, {
          height: ate,
          opacity: 1,
          duration: .38,
          ease: "power3.out",
          clearProps: "all"
        });
      } else {
        d.classList.add("fechando");
        gsap.set(r, {
          overflow: "hidden",
          height: r.getBoundingClientRect().height
        });
        gsap.to(r, {
          height: 0,
          opacity: 0,
          duration: .28,
          ease: "power2.inOut",
          onComplete: () => {
            d.open = false;
            d.classList.remove("fechando");
            gsap.set(r, { clearProps: "all" });
          }
        });
      }
    });
  });
})();
(() => {
  const celular = matchMedia("(max-width: 767px)"), faixaMenu = matchMedia("(max-width: 860px)");
  const listas = [...document.querySelectorAll(".s-planos-grade .s-func-lista")].map((ul) => ({
    ul,
    orig: [...ul.children]
  }));
  const ordena = () => listas.forEach(({ ul, orig }) => {
    const lista = celular.matches ? orig.filter((l) => l.dataset.movel).sort((a, b) => a.dataset.movel - b.dataset.movel).concat(orig.filter((l) => !l.dataset.movel)) : orig;
    lista.forEach((l) => ul.appendChild(l));
  });
  ordena();
  celular.addEventListener("change", ordena);
  const header = document.querySelector("body > header"), menu = document.getElementById("menu-mobile");
  if (header) {
    const raiz = document.documentElement, nav = header.querySelector(".nav");
    const mede = () => {
      raiz.style.setProperty("--alt-header", header.offsetHeight + "px");
      if (!nav) return;
      const cn = getComputedStyle(nav), cr = getComputedStyle(raiz);
      const conteudo = nav.getBoundingClientRect().height - parseFloat(cn.paddingTop) - parseFloat(cn.paddingBottom);
      const pad = parseFloat(cr.getPropertyValue("--cab-pad")) || 20, padRolado = parseFloat(cr.getPropertyValue("--cab-pad-rolado")) || 8;
      raiz.style.setProperty("--cab-cheio", Math.round(conteudo + 2 * pad) + "px");
      raiz.style.setProperty("--cab-rolado", Math.round(conteudo + 2 * padRolado) + "px");
    };
    mede();
    if ("ResizeObserver" in window) {
      const ro = new ResizeObserver(mede);
      ro.observe(header);
      if (nav) ro.observe(nav);
    }
    addEventListener("resize", mede);
    faixaMenu.addEventListener("change", mede);
    let ultimoY = scrollY, agendado = false;
    const atualiza = () => {
      agendado = false;
      const y = scrollY;
      header.classList.toggle("rolado", !faixaMenu.matches && y > 24);
      if (!faixaMenu.matches || y < 90 || menu && !menu.hidden) header.classList.remove("some");
      else if (y > ultimoY + 4) header.classList.add("some");
      else if (y < ultimoY - 4) header.classList.remove("some");
      ultimoY = y;
    };
    addEventListener("scroll", () => {
      if (!agendado) {
        agendado = true;
        requestAnimationFrame(atualiza);
      }
    }, { passive: true });
    header.addEventListener("focusin", () => header.classList.remove("some"));
    atualiza();
    faixaMenu.addEventListener("change", atualiza);
  }
})();
(() => {
  const celular = matchMedia("(max-width: 860px)");
  const bt = document.querySelector(".menu-btn"), menu = document.getElementById("menu-mobile");
  if (bt && menu) {
    const abre = (v) => {
      menu.hidden = !v;
      bt.setAttribute("aria-expanded", String(v));
      bt.setAttribute("aria-label", v ? "Fechar menu" : "Abrir menu");
    };
    bt.addEventListener("click", () => {
      const v = menu.hidden;
      abre(v);
      if (v) menu.querySelector("a").focus();
    });
    menu.addEventListener("click", (e) => {
      if (e.target.closest("a")) abre(false);
    });
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && !menu.hidden) {
        abre(false);
        bt.focus();
      }
    });
    document.addEventListener("click", (e) => {
      if (!menu.hidden && !menu.contains(e.target) && !bt.contains(e.target)) abre(false);
    });
    celular.addEventListener("change", () => {
      if (!celular.matches) abre(false);
    });
  }
  const barra = document.querySelector(".barra-cta"), hero = document.querySelector(".hero, .pg-topo"), fim = document.querySelector(".s-cta");
  if (barra && hero) {
    let heroNaTela = true, fimNaTela = false;
    const atualiza = () => barra.classList.toggle("mostra", !heroNaTela && !fimNaTela);
    new IntersectionObserver(([e]) => {
      heroNaTela = e.isIntersecting;
      atualiza();
    }).observe(hero);
    if (fim) new IntersectionObserver(([e]) => {
      fimNaTela = e.isIntersecting;
      atualiza();
    }).observe(fim);
  }
  document.querySelectorAll(".s-planos-grade > .s-plano").forEach((c, n) => {
    const ul = c.querySelector(".s-func-lista");
    if (!ul) return;
    const extra = ul.children.length - 4;
    if (extra < 2) return;
    ul.id = ul.id || "recursos-plano-" + (n + 1);
    c.classList.add("recolhido");
    const b = document.createElement("button");
    b.type = "button";
    b.className = "s-plano-mais";
    b.setAttribute("aria-controls", ul.id);
    b.setAttribute("aria-expanded", "false");
    const texto = (aberto) => aberto ? "Ver menos" : "Ver todos os recursos (+" + extra + ")";
    b.textContent = texto(false);
    b.addEventListener("click", () => {
      const aberto = !c.classList.toggle("recolhido");
      b.setAttribute("aria-expanded", String(aberto));
      b.textContent = texto(aberto);
    });
    ul.after(b);
  });
})();

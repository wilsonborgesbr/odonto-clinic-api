// Lê as variáveis do protótipo (docs/prototipo-grafico-produtividade.html) e confere os contrastes WCAG nos dois temas.
// Uso: node docs/verificar-contraste-grafico.js   (sai com código 1 se algum par exigido ficar abaixo do mínimo)
const fs = require('fs');
const html = fs.readFileSync(require('path').join(__dirname, 'prototipo-grafico-produtividade.html'), 'utf8');

function block(sel) {
  const a = html.indexOf(sel + '{'); const b = html.indexOf('\n}', a);
  const body = html.slice(a + sel.length + 1, b);
  const out = {};
  body.replace(/\/\*[\s\S]*?\*\//g, '').split(';').forEach((d) => {
    const i = d.indexOf(':'); if (i < 0) return;
    const k = d.slice(0, i).trim(); const v = d.slice(i + 1).trim();
    if (k.startsWith('--')) out[k] = v;
  });
  return out;
}
const light = block(':root');
const dark = Object.assign({}, light, block(':root[data-theme="dark"]'));

function resolve(tokens, name, depth = 0) {
  let v = tokens[name]; if (v == null) throw new Error('sem token ' + name);
  const m = /^var\((--[\w-]+)\)$/.exec(v); if (m && depth < 10) return resolve(tokens, m[1], depth + 1);
  return v;
}
function parse(c) {
  c = c.trim();
  let m = /^#([0-9a-f]{6})$/i.exec(c); if (m) { const n = parseInt(m[1], 16); return [n >> 16, (n >> 8) & 255, n & 255, 1]; }
  m = /^rgb\((\d+) (\d+) (\d+)(?: \/ ([\d.]+))?\)$/.exec(c); if (m) return [+m[1], +m[2], +m[3], m[4] == null ? 1 : +m[4]];
  throw new Error('cor inválida ' + c);
}
const over = (fg, bg) => [0, 1, 2].map((i) => fg[i] * fg[3] + bg[i] * (1 - fg[3])).concat([1]);
const lin = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); };
const lum = (c) => 0.2126 * lin(c[0]) + 0.7152 * lin(c[1]) + 0.0722 * lin(c[2]);
const ratio = (a, b) => { const x = lum(a), y = lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); };
const hex = (c) => '#' + c.slice(0, 3).map((v) => Math.round(v).toString(16).padStart(2, '0')).join('').toUpperCase();

// [descrição, token do primeiro plano, token do fundo(s), mínimo, tipo]
// fundo pode ser "a>b": b sob a (a semitransparente sobre b)
const P = [
  // ---- texto (4,5:1) ----
  ['Texto principal (título, número grande)', '--card-fg', '--card-bg', 4.5, 'texto'],
  ['Texto secundário (legendas, rótulos de totais)', '--card-fg-2', '--card-bg', 4.5, 'texto'],
  ['Texto discreto (subtítulo, “vs mês anterior”)', '--card-fg-3', '--card-bg', 4.5, 'texto'],
  ['Rótulos dos eixos (11 px)', '--axis', '--card-bg', 4.5, 'texto'],
  ['Link e item selecionado (Mostrar valores, Abrir agenda)', '--link', '--card-bg', 4.5, 'texto'],
  ['Link sobre faixa de aviso do menu Exportar', '--link', '--surface-2', 4.5, 'texto'],
  ['Texto do menu sobre o painel', '--fg', '--panel-bg', 4.5, 'texto'],
  ['Descrição do menu sobre o painel', '--fg-2', '--panel-bg', 4.5, 'texto'],
  ['Texto do menu sobre o item em foco/hover', '--fg', '--primary-soft', 4.5, 'texto'],
  ['Link sobre item em foco/hover do menu', '--link', '--primary-soft', 4.5, 'texto'],
  ['Texto do botão Exportar sobre o card', '--fg-2', '--card-bg', 4.5, 'texto'],
  ['Texto dos botões de ano (não selecionado)', '--fg-2', '--surface-3', 4.5, 'texto'],
  ['Branco sobre azul (ano selecionado, botão primário)', '--on-primary', '--primary', 4.5, 'texto'],
  ['Selo bom (verde)', '--success-fg', '--success-soft>--card-bg', 4.5, 'texto'],
  ['Selo ruim (vermelho)', '--danger-fg', '--danger-soft>--card-bg', 4.5, 'texto'],
  ['Selo neutro', '--neutral-fg', '--neutral-soft>--card-bg', 4.5, 'texto'],
  ['Balão: valor', '--tip-fg', '--tip-bg', 4.5, 'texto'],
  ['Balão: data e rótulos', '--tip-fg-3', '--tip-bg', 4.5, 'texto'],
  ['Aviso (toast)', '--toast-fg', '--toast-bg', 4.5, 'texto'],
  ['Aviso de erro (toast)', '#FFFFFF', '--toast-err-bg', 4.5, 'texto'],
  ['Estado vazio/erro: título', '--card-fg', '--surface-2', 4.5, 'texto'],
  ['Estado vazio/erro: texto', '--card-fg-3', '--surface-2', 4.5, 'texto'],
  // ---- elementos gráficos (3:1) ----
  ['Linha da Produtividade', '--line', '--card-bg', 3, 'gráfico'],
  ['Ponto marcado (anel) da Produtividade', '--dot-ring', '--card-bg', 3, 'gráfico'],
  ['Linha tracejada de comparação', '--compare', '--card-bg', 3, 'gráfico'],
  ['Barras de Receita', '--positive', '--card-bg', 3, 'gráfico'],
  ['Barras de Despesa', '--negative', '--card-bg', 3, 'gráfico'],
  ['Linha de Lucro líquido', '--profit', '--card-bg', 3, 'gráfico'],
  ['Linha do zero (quando há lucro negativo)', '--baseline', '--card-bg', 3, 'gráfico'],
  ['Marcas de cor da Receita no balão', '--positive', '--tip-bg', 3, 'gráfico'],
  ['Marcas de cor da Despesa no balão', '--negative', '--tip-bg', 3, 'gráfico'],
  ['Marcas de cor do Lucro no balão', '--profit', '--tip-bg', 3, 'gráfico'],
  ['Barra de Receita ao lado da de Despesa', '--positive', '--negative', 1.0, 'info'],
  ['Anel de foco do teclado', '--focus', '--card-bg', 3, 'gráfico'],
  ['Ícone do olho e das setas', '--card-fg-3', '--card-bg', 3, 'gráfico'],
  ['Ícone dentro dos círculos do estado vazio/erro', '--fg-3', '--surface-3', 3, 'gráfico'],
  ['Chave “Comparar” desligada (contorno)', '--fg-3', '--card-bg', 3, 'gráfico'],
  ['Chave “Comparar” ligada (fundo azul)', '--primary', '--card-bg', 3, 'gráfico'],
  // ---- decorativos (informados, sem exigência) ----
  ['Linhas de grade (decorativas)', '--grid>--card-bg', '--card-bg', 0, 'decorativo'],
  ['Linha vertical do cursor (decorativa; o ponto marcado carrega a informação)', '--cursor>--card-bg', '--card-bg', 0, 'decorativo'],
];

function colorOf(tokens, spec, bgForAlpha) {
  if (spec.startsWith('#')) return parse(spec);
  if (spec.includes('>')) {
    const [a, b] = spec.split('>');
    return over(parse(resolve(tokens, a)), colorOf(tokens, b));
  }
  const c = parse(resolve(tokens, spec));
  return c[3] < 1 ? over(c, bgForAlpha || parse(resolve(tokens, '--card-bg'))) : c;
}

// ============ Conjunto 2: tokens bokka-* do app (src/index.css), pares da auditoria §9.3 ============
// Lê o @theme (claro) e o bloco :root[data-theme="dark"] do index.css. Tokens em oklch (tone-*) ficam de fora.
const css = fs.readFileSync(require('path').join(__dirname, '..', 'odonto-clinic-web', 'src', 'index.css'), 'utf8').replace(/\r/g, '');
function cssVars(texto) {
  const out = {};
  for (const m of texto.matchAll(/(--[\w-]+):\s*([^;]+);/g)) out[m[1]] = m[2].trim().replace(/\s*\/\*.*$/, '');
  return out;
}
const iDark = css.indexOf(':root[data-theme="dark"] {');
let fim = iDark;
let prof = 0;
for (; fim < css.length; fim++) {
  if (css[fim] === '{') prof++;
  if (css[fim] === '}' && --prof === 0) break;
}
const lightApp = cssVars(css.slice(0, iDark));
const darkApp = Object.assign({}, lightApp, cssVars(css.slice(iDark, fim + 1)));
const S = (n) => '--color-bokka-' + n;
// [descrição, primeiro plano, fundo, mínimo, tipo]; fundo "a>b" = a (semitransparente) sobre b
const PAPP = [
  // ---- texto (4,5:1) ----
  ['Link sobre a página', S('link'), S('page'), 4.5, 'texto'],
  ['Link sobre o cartão', S('link'), S('surface'), 4.5, 'texto'],
  ['Texto principal sobre o cartão', S('ink'), S('surface'), 4.5, 'texto'],
  ['Texto principal sobre superfície 2', S('ink'), S('surface-2'), 4.5, 'texto'],
  ['Texto secundário sobre o cartão', S('ink-2'), S('surface'), 4.5, 'texto'],
  ['Texto discreto (ink-3) sobre a página', S('ink-3'), S('page'), 4.5, 'texto'],
  ['Texto discreto (ink-3) sobre o cartão', S('ink-3'), S('surface'), 4.5, 'texto'],
  ['Texto discreto (ink-3) sobre superfície 3', S('ink-3'), S('surface-3'), 4.5, 'texto'],
  ['Azul de destaque como texto sobre o cartão', S('primary-text'), S('surface'), 4.5, 'texto'],
  ['Azul de destaque sobre primary-soft', S('primary-text'), S('primary-soft'), 4.5, 'texto'],
  ['Selo sucesso', S('success-ink'), S('success-soft') + '>' + S('surface'), 4.5, 'texto'],
  ['Selo aviso', S('warning-ink'), S('warning-soft') + '>' + S('surface'), 4.5, 'texto'],
  ['Selo erro', S('danger-ink'), S('danger-soft') + '>' + S('surface'), 4.5, 'texto'],
  ['Selo info', S('info-ink'), S('info-soft') + '>' + S('surface'), 4.5, 'texto'],
  ['Selo neutro', S('neutral-ink'), S('neutral-soft') + '>' + S('surface'), 4.5, 'texto'],
  ['Texto do aviso (toast)', S('toast-fg'), S('toast-bg'), 4.5, 'texto'],
  ['Branco sobre o botão primário', '#FFFFFF', S('primary'), 4.5, 'texto'],
  ['Branco sobre o botão de perigo', '#FFFFFF', S('danger-solid'), 4.5, 'texto'],
  ['Branco sobre o botão de perigo com o mouse em cima', '#FFFFFF', S('danger-solid-hover'), 4.5, 'texto'],
  ['Branco sobre o item ativo do menu', '#FFFFFF', S('strong'), 4.5, 'texto'],
  ['Texto sobre bloco ok', S('block-ok-fg'), S('block-ok'), 4.5, 'texto'],
  ['Texto sobre bloco de aviso', S('block-warn-fg'), S('block-warn'), 4.5, 'texto'],
  ['Cor clínica vermelha como texto', '--cond-vermelho-ink', S('surface'), 4.5, 'texto'],
  ['Cor clínica azul como texto', '--cond-azul-ink', S('surface'), 4.5, 'texto'],
  ['Cor clínica verde como texto', '--cond-verde-ink', S('surface'), 4.5, 'texto'],
  ['Cor clínica preta (ausente) como texto', '--cond-preto-ink', S('surface'), 4.5, 'texto'],
  ['Número do dente no odontograma', '--odo-numero', S('surface'), 4.5, 'texto'],
  // ---- componentes e ícones (3:1) ----
  ['Borda de campo de formulário', S('field-edge'), S('surface'), 3, 'componente'],
  ['Anel de foco', S('focus'), S('surface'), 3, 'componente'],
  ['Contorno do dente ausente/incluso (preto clínico)', '--cond-preto-stroke', S('surface'), 3, 'componente'],
  ['Contorno da grade de faces', '--odo-face-stroke', '--odo-face-fill', 3, 'componente'],
  ['Seleção do dente (azul)', '--odo-sel', S('surface'), 3, 'componente'],
  // ---- decorativos (informados, sem exigência) ----
  ['Borda de cartão sobre o cartão', S('border'), S('surface'), 0, 'decorativo'],
  ['Borda forte sobre o cartão', S('border-strong'), S('surface'), 0, 'decorativo'],
];

function rodar(titulo, lightTokens, darkTokens, pares) {
  const resultado = { claro: [], escuro: [] };
  let nFalhas = 0;
  for (const [nome, tokens] of [['claro', lightTokens], ['escuro', darkTokens]]) {
    for (const [desc0, fgS, bgS, min, tipo, nota] of pares) {
      let desc = desc0;
      let bg, fg;
      try {
        bg = colorOf(tokens, bgS);
        fg = colorOf(tokens, fgS, bg);
      } catch (e) {
        resultado[nome].push({ erro: desc + ' -> ' + e.message });
        nFalhas++;
        continue;
      }
      const r = ratio(fg, bg);
      const ok = tipo === 'info' || tipo === 'decorativo' ? null : r >= min;
      let okFinal = ok;
      // Pendência já conhecida do tema CLARO (o claro não muda sem aprovação do Wilson; auditoria §5.5 / §13.4): só informa.
      if (ok === false && nome === 'claro' && nota === 'claro-pendente') {
        okFinal = null;
        desc += ' [PENDENTE no claro, decisão do Wilson]';
      }
      if (okFinal === false) nFalhas++;
      resultado[nome].push({ desc, fgHex: hex(fg), bgHex: hex(bg), r: Math.round(r * 100) / 100, min, tipo, ok: okFinal });
    }
  }
  console.log('\n########## ' + titulo + ' ##########');
  for (const tema of ['claro', 'escuro']) {
    console.log('\n=== ' + tema + ' ===');
    resultado[tema].forEach((x) =>
      console.log(
        x.erro
          ? 'ERRO  ' + x.erro
          : (x.ok === false ? 'FALHA ' : x.ok === null ? 'info  ' : 'ok    ') +
              String(x.r).padEnd(6) + ' (min ' + x.min + ') ' + x.fgHex + ' / ' + x.bgHex + '  ' + x.desc,
      ),
    );
  }
  return nFalhas;
}

let falhas = 0;
falhas += rodar('Gráficos de produtividade e fluxo de caixa (protótipo)', light, dark, P);
falhas += rodar('Tokens bokka-* do app (src/index.css, auditoria §9.3)', lightApp, darkApp, PAPP);
console.log('\nFalhas:', falhas);
process.exit(falhas ? 1 : 0);

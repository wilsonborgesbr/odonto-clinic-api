// Gera paridade.json: contas a receber e o resultado do caixa.ts REAL do frontend, para o teste de paridade do backend
// (RegraCaixaMongoLocalTest). Rodar de novo só se a regra oficial mudar. Na raiz do projeto, com Node 23.6 ou mais novo:
//   node src/test/resources/caixa/gerar-paridade.mjs
import { writeFileSync } from 'node:fs';
import { recebidoPorMes } from '../../../../odonto-clinic-web/src/lib/caixa.ts';

// Sorteio com semente fixa: a massa sai sempre igual
let semente = 20261217;
const sorteio = () => {
  semente = (semente + 0x6d2b79f5) | 0;
  let t = Math.imul(semente ^ (semente >>> 15), 1 | semente);
  t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
  return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
};
const inteiro = (de, ate) => de + Math.floor(sorteio() * (ate - de + 1));
const escolher = (lista) => lista[inteiro(0, lista.length - 1)];
const dois = (n) => String(n).padStart(2, '0');
// Muitas datas na virada de mês e de ano, onde um fuso errado muda o resultado
const data = () => {
  const ano = inteiro(2025, 2027);
  const mes = inteiro(1, 12);
  const ultimo = new Date(Date.UTC(ano, mes, 0)).getUTCDate();
  return `${ano}-${dois(mes)}-${dois(escolher([1, 1, ultimo, ultimo, inteiro(1, ultimo)]))}`;
};
// Valores de duas casas e alguns com o ruído de ponto flutuante que uma soma em double deixa
const dinheiro = () => escolher([inteiro(1, 200000) / 100, inteiro(1, 200000) / 100, 0.1 + 0.2, 1.005, 19.99 * 3]);

const recebimento = () => {
  const valor = dinheiro();
  const r = { valor, data: data() };
  const tipo = inteiro(0, 5);
  if (tipo === 0) r.valorLiquido = null; // taxa do Asaas ainda não chegou
  else if (tipo === 1) r.valorLiquido = 0; // a taxa engoliu o valor
  else if (tipo <= 3) r.valorLiquido = Math.round(valor * 98.01) / 100;
  else r.valorLiquido = valor;
  if (inteiro(0, 4) === 0) r.estornadoEm = '2026-11-03T10:00:00';
  if (inteiro(0, 6) === 0) r.valorDevolvido = dinheiro(); // já descontado de valor: não pode sair de novo
  if (inteiro(0, 15) === 0) r.data = null;
  return r;
};

const contas = [];
for (let i = 0; i < 400; i++) {
  const recebimentos = inteiro(0, 3) === 0 ? null : Array.from({ length: inteiro(0, 4) }, recebimento);
  const historico = (recebimentos ?? []).filter((r) => !r.estornadoEm).reduce((s, r) => s + r.valor, 0);
  const status = escolher(['PAGO', 'PAGO', 'PENDENTE', 'ATRASADO', 'CANCELADO']);
  contas.push({
    pacienteId: `p${inteiro(1, 40)}`,
    status,
    valorTotal: dinheiro(),
    valorPago: escolher([null, historico, historico, historico + dinheiro(), 0]),
    dataPagamento: inteiro(0, 12) > (status === 'PAGO' ? 0 : 6) ? data() : null, // fora do PAGO não pode contar
    recebimentos,
  });
}

const esperado = Object.fromEntries([...recebidoPorMes(contas)].sort(([a], [b]) => a.localeCompare(b)));
const linhas = contas.map((c) => '    ' + JSON.stringify(c)).join(',\n');
writeFileSync(new URL('./paridade.json', import.meta.url),
  `{\n  "centavosPorMes": ${JSON.stringify(esperado)},\n  "contas": [\n${linhas}\n  ]\n}\n`);
console.log(`${contas.length} contas, ${Object.keys(esperado).length} meses`);

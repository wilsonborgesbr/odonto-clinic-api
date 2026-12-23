/*
 * Migração da conta única (docs/contrato-conta-unica.md, seção 8): cria uma Conta por e-mail e liga os vínculos (users).
 *
 *   - E-mail com 1 vínculo com senha: a Conta copia o hash, a versão de sessão, a confirmação de e-mail e a foto.
 *   - E-mail com 2 ou mais vínculos com senha: se todos têm o mesmo hash, igual ao caso anterior; se não (dúvida sobre a
 *     senha), a Conta nasce com senhaBloqueada e sem senha: a pessoa redefine por Esqueci minha senha, que vale para
 *     todas as clínicas.
 *   - Convites ainda não aceitos (PENDENTE_ATIVACAO) não entram: ligam-se à conta no aceite.
 *   - E-mail que já tem Conta criada pelo sistema novo não é tocado. Um vínculo sem contaId com esse e-mail não é ligado
 *     (a senha dele pode ser outra) e aparece no relatório como "a revisar"; o sistema novo não cria esses vínculos.
 *   - Conta sem nenhum vínculo ativo recebe semVinculoAtivoDesde = agora (o prazo de 12 meses começa na migração).
 *   - A foto mais recente de usuario_fotos entre os vínculos é copiada para conta_fotos.
 *
 * Nada é apagado: users.password, users.versaoSessao, users.emailConfirmado e usuario_fotos ficam (plano de volta).
 * Idempotente e retomável: cada Conta criada guarda migracao.vinculos; rodar de novo só completa o que faltou.
 * Não imprime e-mail completo, senha nem hash (só e-mails mascarados nos exemplos).
 *
 * Uso (mongosh):
 *   Dry-run : mongosh "<uri-com-banco>" --quiet --file scripts/migracao-conta-unica.js
 *   Apply   : APPLY=true CONFIRM_DB=<nome-do-banco> mongosh "<uri-com-banco>" --quiet --file scripts/migracao-conta-unica.js
 *   Self-test: SELFTEST=true mongosh --quiet --nodb --file scripts/migracao-conta-unica.js
 *
 * No Docker local (Git Bash: MSYS_NO_PATHCONV=1):
 *   docker cp scripts/migracao-conta-unica.js bokka-mongo:/tmp/migracao-conta-unica.js
 *   docker exec bokka-mongo mongosh sistema_clinica --quiet --file /tmp/migracao-conta-unica.js
 *   docker exec -e APPLY=true -e CONFIRM_DB=sistema_clinica bokka-mongo mongosh sistema_clinica --quiet --file /tmp/migracao-conta-unica.js
 *
 * APPLY exige CONFIRM_DB igual ao nome do banco conectado (trava contra rodar no banco errado).
 */

const EMAIL_UNICO = 'contas_email_unique';
const VINCULO_UNICO = 'users_conta_clinica_unique';

function normalizar(email) {
  return typeof email === 'string' ? email.trim().toLowerCase() : null;
}

function temSenha(u) {
  return typeof u.password === 'string' && u.password.length > 0 && u.statusConta !== 'PENDENTE_ATIVACAO';
}

function mascarar(email) {
  const [local, dominio] = String(email).split('@');
  return (local || '').slice(0, 1) + '***@' + (dominio || '').slice(0, 1) + '***';
}

/**
 * Decide o que fazer com um e-mail. Função pura (testada no SELFTEST).
 * users: vínculos com este e-mail; conta: Conta já existente para o e-mail (ou null); ativo(u): o vínculo dá acesso hoje.
 */
function planejar(email, users, conta, ativo, agora) {
  const semConta = users.filter((u) => !u.contaId);
  const credenciados = semConta.filter(temSenha);
  const pendentes = semConta.filter((u) => u.statusConta === 'PENDENTE_ATIVACAO').length;

  if (conta) {
    const daMigracao = conta.migracao && Array.isArray(conta.migracao.vinculos) ? conta.migracao.vinculos : null;
    const faltam = daMigracao ? credenciados.filter((u) => daMigracao.includes(String(u._id))) : [];
    const aguardando = credenciados.filter((u) => !daMigracao || !daMigracao.includes(String(u._id))).length;
    return { acao: faltam.length ? 'RETOMAR' : 'NADA', motivo: 'CONTA_EXISTENTE', vinculos: faltam.map((u) => String(u._id)),
      pendentes, aguardando };
  }
  if (credenciados.length === 0) {
    return { acao: 'NADA', motivo: pendentes ? 'SO_CONVITES' : 'SEM_SENHA', vinculos: [], pendentes, aguardando: 0 };
  }

  const hashes = new Set(credenciados.map((u) => u.password));
  const certa = hashes.size === 1;
  const confirmados = credenciados.filter((u) => u.emailConfirmado !== false);
  const datas = (campo) => credenciados.map((u) => u[campo]).filter((d) => d instanceof Date).sort((x, y) => y - x);
  const contaNova = {
    email,
    password: certa ? credenciados[0].password : null,
    senhaBloqueada: !certa,
    versaoSessao: Math.max(0, ...credenciados.map((u) => (typeof u.versaoSessao === 'number' ? u.versaoSessao : 0))),
    emailConfirmado: confirmados.length === credenciados.length,
    emailConfirmadoEm: datas('emailConfirmadoEm')[0] || null,
    semVinculoAtivoDesde: credenciados.some(ativo) ? null : agora,
    createdAt: agora,
    updatedAt: agora,
  };
  const motivo = credenciados.length === 1 ? 'UNICO' : (certa ? 'MESMA_SENHA' : 'BLOQUEADA');
  return { acao: 'CRIAR', motivo, conta: contaNova, vinculos: credenciados.map((u) => String(u._id)), pendentes, aguardando: 0 };
}

function selfTest() {
  const eq = (a, b, msg) => { if (JSON.stringify(a) !== JSON.stringify(b)) throw new Error(`SELFTEST falhou: ${msg} esperado=${JSON.stringify(b)} obtido=${JSON.stringify(a)}`); };
  const agora = new Date('2027-01-10T12:00:00Z');
  const sim = () => true;
  const nao = () => false;
  const u = (id, extra) => Object.assign({ _id: id, password: 'hash-' + id, statusConta: 'ATIVO', ativo: true }, extra || {});

  let p = planejar('a@x.com', [u('1', { versaoSessao: 3, emailConfirmado: false })], null, sim, agora);
  eq([p.acao, p.motivo, p.conta.password, p.conta.senhaBloqueada, p.conta.versaoSessao, p.conta.emailConfirmado, p.conta.semVinculoAtivoDesde],
    ['CRIAR', 'UNICO', 'hash-1', false, 3, false, null], 'um vínculo copia o hash');

  p = planejar('a@x.com', [u('1'), u('2')], null, sim, agora);
  eq([p.motivo, p.conta.password, p.conta.senhaBloqueada, p.vinculos], ['BLOQUEADA', null, true, ['1', '2']], 'senhas diferentes bloqueiam');

  p = planejar('a@x.com', [u('1', { password: 'h' }), u('2', { password: 'h' })], null, sim, agora);
  eq([p.motivo, p.conta.password, p.conta.senhaBloqueada], ['MESMA_SENHA', 'h', false], 'mesmo hash não tem dúvida');

  p = planejar('a@x.com', [u('1'), u('2', { password: null, statusConta: 'PENDENTE_ATIVACAO' })], null, sim, agora);
  eq([p.motivo, p.vinculos, p.pendentes], ['UNICO', ['1'], 1], 'convite pendente fica de fora');

  p = planejar('a@x.com', [u('1', { password: null, statusConta: 'PENDENTE_ATIVACAO' })], null, sim, agora);
  eq([p.acao, p.motivo], ['NADA', 'SO_CONVITES'], 'só convite: nada');

  p = planejar('a@x.com', [u('1', { ativo: false })], null, nao, agora);
  eq(p.conta.semVinculoAtivoDesde, agora, 'sem vínculo ativo começa o prazo');

  p = planejar('a@x.com', [u('1', { contaId: 'c1' }), u('2')], { _id: 'c1', migracao: { vinculos: ['1', '2'] } }, sim, agora);
  eq([p.acao, p.vinculos], ['RETOMAR', ['2']], 'retoma o que faltou');

  p = planejar('a@x.com', [u('1', { contaId: 'c1' }), u('2')], { _id: 'c1' }, sim, agora);
  eq([p.acao, p.aguardando], ['NADA', 1], 'conta do sistema novo: vínculo sem conta não é ligado');

  p = planejar('a@x.com', [u('1', { contaId: 'c1' })], { _id: 'c1', migracao: { vinculos: ['1'] } }, sim, agora);
  eq(p.acao, 'NADA', 'segunda rodada não faz nada');

  eq(mascarar('wilson@gmail.com'), 'w***@g***', 'máscara');
  print('SELFTEST OK');
}

function executar() {
  const APPLY = process.env.APPLY === 'true';
  const dbName = db.getName();
  if (APPLY && process.env.CONFIRM_DB !== dbName) {
    throw new Error(`APPLY exige CONFIRM_DB=${dbName} (banco conectado). Abortado sem alterar nada.`);
  }
  const agora = new Date();

  print('='.repeat(78));
  print(`Migração da conta única - banco: ${dbName} - modo: ${APPLY ? 'APPLY (GRAVA)' : 'DRY-RUN (não grava)'}`);
  print('='.repeat(78));

  if (APPLY) {
    db.contas.createIndex({ email: 1 }, { name: EMAIL_UNICO, unique: true });
    db.users.createIndex({ contaId: 1, clinicaId: 1 }, { name: VINCULO_UNICO, unique: true,
      partialFilterExpression: { contaId: { $type: 2 } } });
  }

  const clinicasAtivas = new Set(db.clinicas.find({ ativo: true }, { _id: 1 }).toArray().map((c) => String(c._id)));
  const cadastrosInativos = new Set();
  for (const col of ['funcionarios', 'dentistas']) {
    db.getCollection(col).find({ ativo: false }, { _id: 1, clinicaId: 1 }).forEach((d) => cadastrosInativos.add(String(d._id)));
  }
  const ativo = (u) => u.ativo === true && !['BLOQUEADO', 'PENDENTE_ATIVACAO'].includes(u.statusConta)
    && clinicasAtivas.has(String(u.clinicaId))
    && (u.role === 'PROPRIETARIO' || !((u.funcionarioId && cadastrosInativos.has(String(u.funcionarioId)))
      || (u.dentistaId && cadastrosInativos.has(String(u.dentistaId)))));

  const porEmail = new Map();
  let semEmail = 0;
  db.users.find({}, { email: 1, password: 1, clinicaId: 1, contaId: 1, ativo: 1, statusConta: 1, role: 1, funcionarioId: 1,
    dentistaId: 1, versaoSessao: 1, emailConfirmado: 1, emailConfirmadoEm: 1 }).forEach((u) => {
    const email = normalizar(u.email);
    if (!email) { semEmail++; return; }
    if (!porEmail.has(email)) porEmail.set(email, []);
    porEmail.get(email).push(u);
  });
  const contas = new Map();
  db.contas.find({}, { email: 1, migracao: 1, emailConfirmado: 1 }).forEach((c) => contas.set(normalizar(c.email), c));

  const r = { emails: porEmail.size, UNICO: 0, MESMA_SENHA: 0, BLOQUEADA: 0, RETOMAR: 0, vinculos: 0, fotos: 0,
    semVinculoAtivo: 0, pendentes: 0, aguardando: 0, jaMigrados: 0, conflitos: 0 };
  const exemplosBloqueadas = [];

  for (const [email, users] of porEmail) {
    const conta = contas.get(email) || null;
    const plano = planejar(email, users, conta, ativo, agora);
    r.pendentes += plano.pendentes;
    r.aguardando += plano.aguardando;
    if (plano.acao === 'NADA') {
      if (conta) r.jaMigrados++;
      continue;
    }
    // Os _id originais (ObjectId ou texto), nunca convertidos: o filtro precisa casar com o tipo gravado
    const idsOriginais = new Map(users.map((u) => [String(u._id), u._id]));
    const ids = plano.vinculos.map((id) => idsOriginais.get(id));
    const foto = db.usuario_fotos.find({ _id: { $in: ids } }).sort({ atualizadoEm: -1 }).limit(1).toArray()[0] || null;
    r.vinculos += ids.length;
    if (foto) r.fotos++;
    if (plano.acao === 'RETOMAR') {
      r.RETOMAR++;
    } else {
      r[plano.motivo]++;
      if (plano.conta.semVinculoAtivoDesde) r.semVinculoAtivo++;
      if (plano.motivo === 'BLOQUEADA' && exemplosBloqueadas.length < 10) exemplosBloqueadas.push(mascarar(email) + ' (' + ids.length + ' clínicas)');
    }
    if (!APPLY) continue;

    let contaId;
    let emailConfirmado;
    if (plano.acao === 'CRIAR') {
      const doc = Object.assign({}, plano.conta, { _class: 'com.example.demo.model.Conta',
        migracao: { em: agora, motivo: plano.motivo, vinculos: plano.vinculos } });
      if (foto) doc.fotoAtualizadaEm = foto.atualizadoEm || agora;
      if (doc.password === null) delete doc.password;
      if (doc.emailConfirmadoEm === null) delete doc.emailConfirmadoEm;
      if (doc.semVinculoAtivoDesde === null) delete doc.semVinculoAtivoDesde;
      try {
        contaId = db.contas.insertOne(doc).insertedId;
      } catch (e) {
        r.conflitos++;
        continue;
      }
      emailConfirmado = doc.emailConfirmado;
    } else {
      contaId = conta._id;
      emailConfirmado = conta.emailConfirmado !== false;
    }
    const set = { contaId: String(contaId), email, emailConfirmado };
    if (foto) {
      db.conta_fotos.updateOne({ _id: contaId }, { $setOnInsert: { tipo: foto.tipo, dados: foto.dados,
        atualizadoEm: foto.atualizadoEm || agora, _class: 'com.example.demo.model.FotoConta' } }, { upsert: true });
      set.fotoAtualizadaEm = foto.atualizadoEm || agora;
    }
    // contaId: null casa com o campo ausente e com o campo nulo
    db.users.updateMany({ _id: { $in: ids }, contaId: null }, { $set: set });
  }

  // Pré-requisito do índice único de clinicas.codigo (criado na subida do backend): nenhum código repetido
  const codigosRepetidos = db.clinicas.aggregate([{ $group: { _id: '$codigo', total: { $sum: 1 } } },
    { $match: { total: { $gt: 1 } } }, { $sort: { _id: 1 } }]).toArray();
  print(`Códigos de clínica repetidos (impedem o índice) ${codigosRepetidos.length}`
    + (codigosRepetidos.length ? ': ' + codigosRepetidos.slice(0, 20).map((c) => `${c._id} (${c.total})`).join(', ') : ''));
  print(`E-mails analisados: ${r.emails} (vínculos sem e-mail: ${semEmail})`);
  print(`Contas a criar: ${r.UNICO + r.MESMA_SENHA + r.BLOQUEADA}`);
  print(`  - 1 clínica, hash copiado ................ ${r.UNICO}`);
  print(`  - várias clínicas, mesmo hash ............ ${r.MESMA_SENHA}`);
  print(`  - várias clínicas, senha bloqueada ....... ${r.BLOQUEADA}`);
  print(`  - sem vínculo ativo (prazo de 12 meses) .. ${r.semVinculoAtivo}`);
  print(`Contas da migração a completar ............. ${r.RETOMAR}`);
  print(`Vínculos a ligar ........................... ${r.vinculos}`);
  print(`Fotos copiadas para a conta ................ ${r.fotos}`);
  print(`Convites pendentes (ligam no aceite) ....... ${r.pendentes}`);
  print(`Vínculos sem conta com e-mail de conta nova (a revisar) ${r.aguardando}`);
  print(`E-mails já com conta (nada a fazer) ........ ${r.jaMigrados}`);
  if (APPLY) print(`Conflitos de e-mail (rodar de novo) ........ ${r.conflitos}`);
  if (exemplosBloqueadas.length) print(`Exemplos de senha bloqueada: ${exemplosBloqueadas.join(', ')}`);

  // Conferência: quem tinha senha continua entrando com a mesma (ou redefine, se a conta ficou bloqueada).
  let mesmaSenha = 0;
  let redefinir = 0;
  let semConta = 0;
  let contaPerdida = 0;
  let divergente = 0;
  const contasPorId = new Map();
  db.contas.find({}, { password: 1, senhaBloqueada: 1 }).forEach((c) => contasPorId.set(String(c._id), c));
  db.users.find({}, { password: 1, statusConta: 1, contaId: 1, email: 1 }).forEach((u) => {
    if (!temSenha(u)) return;
    if (!u.contaId) {
      if (!contas.has(normalizar(u.email)) && !(APPLY && db.contas.countDocuments({ email: normalizar(u.email) }))) semConta++;
      return;
    }
    const c = contasPorId.get(String(u.contaId));
    if (!c) { contaPerdida++; return; }
    if (c.senhaBloqueada === true) { redefinir++; return; }
    if (c.password === u.password) mesmaSenha++; else divergente++;
  });
  print('-'.repeat(78));
  print('Conferência dos vínculos com senha:');
  print(`  - entram com a mesma senha ............... ${mesmaSenha}`);
  print(`  - redefinem por Esqueci minha senha ...... ${redefinir}`);
  print(`  - senha trocada depois pela conta ........ ${divergente}`);
  print(`  - ainda sem conta ........................ ${semConta}${APPLY ? '' : ' (esperado antes do APPLY)'}`);
  print(`  - com contaId de conta inexistente ....... ${contaPerdida}`);
  if (APPLY && (semConta || contaPerdida)) {
    throw new Error('Conferência falhou: há vínculos com senha sem conta válida. Rode de novo para completar.');
  }
  print('='.repeat(78));
}

if (process.env.SELFTEST === 'true') {
  selfTest();
} else {
  executar();
}

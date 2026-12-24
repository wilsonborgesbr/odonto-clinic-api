/*
 * Limpeza única das fotos de usuários que ficaram guardadas sem uso (docs/plano-eliminacao-fotos-usuarios.md, mudança D).
 *
 *   - usuario_fotos: apaga o documento sem usuário, o de usuário com contaId (cópia antiga, sem uso) e o de usuário
 *     inativo sem conta.
 *   - conta_fotos: apaga o documento sem conta.
 *   - Vínculo sem conta, ainda ativo, que perdeu o acesso pelo cadastro de dentista ou funcionário inativo: não apaga;
 *     conta à parte, como "a revisar".
 *   - Trava: se o usuário tem contaId e a conta tem fotoAtualizadaEm, mas não há foto em conta_fotos, a cópia em
 *     usuario_fotos pode ser a única: não é apagada e aparece como "a revisar".
 *
 * Também informa de quantas contas a rotina diária apagaria a foto hoje (30 dias ou mais sem vínculo ativo); o script
 * não faz essa parte. Só grava em usuario_fotos e conta_fotos, e somente apagando. Idempotente.
 * Imprime quantidades e, nos casos "a revisar", os ids dos vínculos. Nunca nome, e-mail ou imagem.
 *
 * Uso (mongosh):
 *   Simulação: mongosh "<uri-com-banco>" --quiet --file scripts/limpeza-fotos-usuarios.js
 *   Apply    : APPLY=true CONFIRM_DB=<nome-do-banco> mongosh "<uri-com-banco>" --quiet --file scripts/limpeza-fotos-usuarios.js
 *   Self-test: SELFTEST=true mongosh --quiet --nodb --file scripts/limpeza-fotos-usuarios.js
 *
 * No Docker local (Git Bash: MSYS_NO_PATHCONV=1):
 *   docker cp scripts/limpeza-fotos-usuarios.js bokka-mongo:/tmp/limpeza-fotos-usuarios.js
 *   docker exec bokka-mongo mongosh sistema_clinica --quiet --file /tmp/limpeza-fotos-usuarios.js
 *
 * APPLY exige CONFIRM_DB igual ao nome do banco conectado (trava contra rodar no banco errado).
 * Depois de restaurar um backup, rodar de novo.
 */

const DIAS_ATE_APAGAR_FOTO = 30;

/**
 * Destino de um documento de usuario_fotos. Função pura (testada no SELFTEST).
 * usuario: o dono do documento (ou null); conta: a Conta do usuário (ou null); temFotoDaConta: há documento em conta_fotos;
 * semAcessoPeloCadastro: o cadastro vinculado está inativo.
 */
function destinoDaCopia(usuario, conta, temFotoDaConta, semAcessoPeloCadastro) {
  if (!usuario) return 'SEM_USUARIO';
  if (usuario.contaId) {
    return conta && conta.fotoAtualizadaEm && !temFotoDaConta ? 'REVISAR' : 'COPIA_SEM_USO';
  }
  if (usuario.ativo !== true) return 'USUARIO_INATIVO';
  return semAcessoPeloCadastro ? 'REVISAR_CADASTRO' : 'MANTER';
}

/** Cadastro de funcionário ou dentista inativo tira o acesso; o proprietário não é barrado por ele. */
function barradoPeloCadastro(u, cadastrosInativos) {
  const inativo = (id) => Boolean(id) && cadastrosInativos.has(String(u.clinicaId) + ':' + String(id));
  return u.role !== 'PROPRIETARIO' && (inativo(u.funcionarioId) || inativo(u.dentistaId));
}

/** Mesma regra de acesso do backend (AcessoUsuarioService e ContaService.vinculosAtivos). */
function temAcesso(u, clinicasAtivas, cadastrosInativos) {
  return u.ativo === true && !['BLOQUEADO', 'PENDENTE_ATIVACAO'].includes(u.statusConta)
    && clinicasAtivas.has(String(u.clinicaId))
    && !barradoPeloCadastro(u, cadastrosInativos);
}

function venceu(conta, agora) {
  return conta.semVinculoAtivoDesde instanceof Date
    && conta.semVinculoAtivoDesde.getTime() <= agora.getTime() - DIAS_ATE_APAGAR_FOTO * 24 * 60 * 60 * 1000;
}

function selfTest() {
  const eq = (a, b, msg) => { if (JSON.stringify(a) !== JSON.stringify(b)) throw new Error(`SELFTEST falhou: ${msg} esperado=${JSON.stringify(b)} obtido=${JSON.stringify(a)}`); };
  const comFoto = { fotoAtualizadaEm: new Date() };

  eq(destinoDaCopia(null, null, false), 'SEM_USUARIO', 'documento órfão');
  eq(destinoDaCopia({ contaId: 'c', ativo: true }, comFoto, true), 'COPIA_SEM_USO', 'usuário ativo com conta: cópia antiga');
  eq(destinoDaCopia({ contaId: 'c', ativo: true }, {}, false), 'COPIA_SEM_USO', 'foto removida pela pessoa');
  eq(destinoDaCopia({ contaId: 'c', ativo: true }, comFoto, false), 'REVISAR', 'trava: conta com foto sem documento');
  eq(destinoDaCopia({ contaId: 'c', ativo: false }, comFoto, false), 'REVISAR', 'trava vale também para inativo');
  eq(destinoDaCopia({ ativo: false }, null, false), 'USUARIO_INATIVO', 'sem conta e inativo');
  eq(destinoDaCopia({}, null, false), 'USUARIO_INATIVO', 'sem o campo ativo não há acesso');
  eq(destinoDaCopia({ ativo: true }, null, false), 'MANTER', 'sem conta e ativo: é a foto em uso');

  eq(destinoDaCopia({ ativo: true }, null, false, true), 'REVISAR_CADASTRO', 'sem conta com cadastro inativo não apaga');
  eq(destinoDaCopia({ ativo: false }, null, false, true), 'USUARIO_INATIVO', 'inativo continua sendo apagado');
  eq(destinoDaCopia({ contaId: 'c', ativo: true }, comFoto, true, true), 'COPIA_SEM_USO', 'com conta a cópia segue sem uso');

  const clinicas = new Set(['k']);
  const inativos = new Set(['k:f1']);
  const u = (extra) => Object.assign({ ativo: true, statusConta: 'ATIVO', clinicaId: 'k', role: 'RECEPCIONISTA' }, extra);
  eq(temAcesso(u(), clinicas, inativos), true, 'vínculo ativo');
  eq(temAcesso(u({ ativo: false }), clinicas, inativos), false, 'vínculo inativo');
  eq(temAcesso(u({ clinicaId: 'x' }), clinicas, inativos), false, 'clínica inativa');
  eq(temAcesso(u({ funcionarioId: 'f1' }), clinicas, inativos), false, 'cadastro inativo');
  eq(temAcesso(u({ funcionarioId: 'f1', role: 'PROPRIETARIO' }), clinicas, inativos), true, 'proprietário não é barrado');

  const agora = new Date('2027-03-01T12:00:00Z');
  const dias = (n) => new Date(agora.getTime() - n * 24 * 60 * 60 * 1000);
  eq([venceu({ semVinculoAtivoDesde: dias(29) }, agora), venceu({ semVinculoAtivoDesde: dias(30) }, agora), venceu({}, agora)],
    [false, true, false], 'prazo de 30 dias');
  print('SELFTEST OK');
}

function executar() {
  const APPLY = process.env.APPLY === 'true';
  const dbName = db.getName();
  if (APPLY && process.env.CONFIRM_DB !== dbName) {
    throw new Error(`APPLY exige CONFIRM_DB=${dbName} (banco conectado). Abortado sem alterar nada.`);
  }

  print('='.repeat(78));
  print(`Limpeza de fotos de usuários - banco: ${dbName} - modo: ${APPLY ? 'APPLY (GRAVA)' : 'SIMULAÇÃO (não grava)'}`);
  print('='.repeat(78));

  // _id é ObjectId (ou texto) e as referências são texto: compara-se sempre como texto e apaga-se pelo _id original.
  // As fotos são lidas antes de usuários e contas: uma conta criada no meio da leitura não faz a foto parecer órfã.
  const idsDasFotosDeConta = db.conta_fotos.find({}, { _id: 1 }).toArray().map((f) => f._id);
  const comFotoDeConta = new Set(idsDasFotosDeConta.map(String));
  const idsDasCopias = db.usuario_fotos.find({}, { _id: 1 }).toArray().map((f) => f._id);
  const usuarios = new Map();
  db.users.find({}, { clinicaId: 1, contaId: 1, ativo: 1, statusConta: 1, role: 1, funcionarioId: 1, dentistaId: 1 })
    .forEach((u) => usuarios.set(String(u._id), u));
  const contas = new Map();
  db.contas.find({}, { fotoAtualizadaEm: 1, semVinculoAtivoDesde: 1 }).forEach((c) => contas.set(String(c._id), c));

  const cadastrosInativos = new Set();
  for (const col of ['funcionarios', 'dentistas']) {
    db.getCollection(col).find({ ativo: false }, { _id: 1, clinicaId: 1 })
      .forEach((d) => cadastrosInativos.add(String(d.clinicaId) + ':' + String(d._id)));
  }

  const r = { SEM_USUARIO: 0, COPIA_SEM_USO: 0, USUARIO_INATIVO: 0, REVISAR: 0, REVISAR_CADASTRO: 0, MANTER: 0 };
  const copiasParaApagar = [];
  const aRevisar = [];
  const aRevisarPeloCadastro = [];
  for (const id of idsDasCopias) {
    const usuario = usuarios.get(String(id)) || null;
    const contaId = usuario && usuario.contaId ? String(usuario.contaId) : null;
    const destino = destinoDaCopia(usuario, contaId ? contas.get(contaId) || null : null, contaId ? comFotoDeConta.has(contaId) : false,
      usuario ? barradoPeloCadastro(usuario, cadastrosInativos) : false);
    r[destino]++;
    if (destino === 'REVISAR') aRevisar.push(String(id));
    else if (destino === 'REVISAR_CADASTRO') aRevisarPeloCadastro.push(String(id));
    else if (destino !== 'MANTER') copiasParaApagar.push(id);
  }
  const fotosSemConta = idsDasFotosDeConta.filter((id) => !contas.has(String(id)));

  const clinicasAtivas = new Set(db.clinicas.find({ ativo: true }, { _id: 1 }).toArray().map((c) => String(c._id)));
  const vinculosPorConta = new Map();
  for (const u of usuarios.values()) {
    if (!u.contaId) continue;
    const chave = String(u.contaId);
    if (!vinculosPorConta.has(chave)) vinculosPorConta.set(chave, []);
    vinculosPorConta.get(chave).push(u);
  }
  const comCopia = new Set(idsDasCopias.map(String));
  const agora = new Date();
  let daRotina = 0;
  for (const [id, conta] of contas) {
    const vinculos = vinculosPorConta.get(id) || [];
    const temFoto = comFotoDeConta.has(id) || vinculos.some((u) => comCopia.has(String(u._id)));
    if (temFoto && venceu(conta, agora) && !vinculos.some((u) => temAcesso(u, clinicasAtivas, cadastrosInativos))) daRotina++;
  }

  print(`Documentos em usuario_fotos: ${idsDasCopias.length}`);
  print(`  - sem usuário (apagar) .................. ${r.SEM_USUARIO}`);
  print(`  - cópia de usuário com conta (apagar) ... ${r.COPIA_SEM_USO}`);
  print(`  - usuário inativo sem conta (apagar) .... ${r.USUARIO_INATIVO}`);
  print(`  - a revisar (mantido) ................... ${r.REVISAR}`);
  print(`  - a revisar: cadastro inativo (mantido) . ${r.REVISAR_CADASTRO}`);
  print(`  - em uso (mantido) ...................... ${r.MANTER}`);
  print(`Documentos em conta_fotos: ${idsDasFotosDeConta.length}`);
  print(`  - sem conta (apagar) .................... ${fotosSemConta.length}`);
  print(`Contas de que a rotina diária apagaria a foto hoje: ${daRotina}`);
  if (aRevisar.length) print(`A revisar (ids dos vínculos): ${aRevisar.join(', ')}`);
  if (aRevisarPeloCadastro.length) print(`A revisar por cadastro inativo (ids dos vínculos): ${aRevisarPeloCadastro.join(', ')}`);

  print('-'.repeat(78));
  if (!APPLY) {
    print(`Simulação: seriam apagados ${copiasParaApagar.length} de usuario_fotos e ${fotosSemConta.length} de conta_fotos.`);
  } else {
    const copias = copiasParaApagar.length ? db.usuario_fotos.deleteMany({ _id: { $in: copiasParaApagar } }).deletedCount : 0;
    const daConta = fotosSemConta.length ? db.conta_fotos.deleteMany({ _id: { $in: fotosSemConta } }).deletedCount : 0;
    print(`Apagados: ${copias} de usuario_fotos e ${daConta} de conta_fotos.`);
  }
  print('='.repeat(78));
}

if (process.env.SELFTEST === 'true') {
  selfTest();
} else {
  executar();
}

// Cenário LOCAL da conta única (docs/contrato-conta-unica.md), para testes de ponta a ponta.
// NUNCA rodar em produção. Recusa qualquer base que não seja sistema_clinica ou odonto_clinic em localhost.
//
// Uso (Docker local):
//   docker exec -i bokka-mongo sh -c 'cat > /tmp/cenario.js && mongosh sistema_clinica --quiet --file /tmp/cenario.js' \
//     < scripts/cenario-conta-unica-local.js
// Pode rodar de novo: apaga e recria só o que é deste cenário (clínicas cu-alfa e cu-beta e e-mails @bokka.local).
//
// Senha de todas as contas: Bokka#2026
//   dono.alfa@bokka.local   -> 1 clínica (Alfa): entra direto
//   multi@bokka.local       -> Alfa e Beta: tela de escolha da clínica; trocar de clínica sem novo login
//   semvinculo@bokka.local  -> vínculo desativado na Alfa: 403 "Você não tem acesso ativo a nenhuma clínica."
//   bloqueada@bokka.local   -> Conta com senha bloqueada e convite pendente na Beta:
//                              /ativar-conta?token=convite-cenario-conta-unica-bloqueada
//                              validar-token devolve contaExistente=false (a tela pede senha nova)
//   existente@bokka.local   -> Conta com senha (só na Alfa) e convite pendente na Beta:
//                              /ativar-conta?token=convite-cenario-conta-unica-existente
//                              validar-token devolve contaExistente=true (a tela pede a senha atual)

const crypto = require('crypto');

const nomeDaBase = db.getName();
if (!['sistema_clinica', 'odonto_clinic'].includes(nomeDaBase)) {
  throw new Error('Base recusada: ' + nomeDaBase + '. Este cenário é só para a base local.');
}
if (/mongodb\.net|atlas/i.test(String(db.getMongo()))) {
  throw new Error('Conexão recusada: parece ser o Atlas.');
}

const HASH = '$2a$10$7x1f9ww06f7oxlA2lw.E4eTEokavzbJgX87FkZRgvu7Oj4k4rubiq'; // Bokka#2026
const agora = new Date();
const CODIGOS = ['cu-alfa', 'cu-beta'];
const EMAILS = ['dono.alfa@bokka.local', 'dono.beta@bokka.local', 'multi@bokka.local', 'semvinculo@bokka.local',
  'bloqueada@bokka.local', 'existente@bokka.local'];
const CONVITES = {
  bloqueada: 'convite-cenario-conta-unica-bloqueada',
  existente: 'convite-cenario-conta-unica-existente',
};
const sha256 = (t) => crypto.createHash('sha256').update(t, 'utf8').digest('hex');

// Limpeza do que é deste cenário
const antigas = db.clinicas.find({ codigo: { $in: CODIGOS } }, { _id: 1 }).toArray().map((c) => c._id.toString());
const usuariosAntigos = db.users.find({ $or: [{ clinicaId: { $in: antigas } }, { email: { $in: EMAILS } }] }, { _id: 1 })
  .toArray().map((u) => u._id.toString());
db.auth_tokens.deleteMany({ $or: [{ userId: { $in: usuariosAntigos } },
  { tokenHash: { $in: Object.values(CONVITES).map(sha256) } }] });
db.users.deleteMany({ $or: [{ clinicaId: { $in: antigas } }, { email: { $in: EMAILS } }] });
db.contas.deleteMany({ email: { $in: EMAILS } });
db.clinicas.deleteMany({ codigo: { $in: CODIGOS } });

function clinica(codigo, nome) {
  return db.clinicas.insertOne({ codigo, nome, emailContato: 'contato@' + codigo + '.bokka.local', ativo: true,
    createdAt: agora, updatedAt: agora, _class: 'com.example.demo.model.Clinica' }).insertedId.toString();
}

function conta(email, extra = {}) {
  return db.contas.insertOne(Object.assign({ email, password: HASH, versaoSessao: 0, emailConfirmado: true,
    emailConfirmadoEm: agora, senhaBloqueada: false, createdAt: agora, updatedAt: agora,
    _class: 'com.example.demo.model.Conta' }, extra)).insertedId.toString();
}

function vinculo(clinicaId, contaId, email, nome, role, extra = {}) {
  const permissoes = role === 'PROPRIETARIO' ? [] : ['DASHBOARD', 'PACIENTES', 'AGENDAMENTOS'];
  return db.users.insertOne(Object.assign({ name: nome, email, password: HASH, clinicaId, contaId, role, permissoes,
    ativo: true, versaoSessao: 0, emailConfirmado: true, emailConfirmadoEm: agora, statusConta: 'ATIVO',
    createdAt: agora, updatedAt: agora, _class: 'com.example.demo.model.User' }, extra)).insertedId.toString();
}

function convite(userId, clinicaId, token, emitidoPor) {
  db.auth_tokens.insertOne({ userId, clinicaId, tokenHash: sha256(token), tipo: 'ATIVACAO_CONTA',
    expiraEm: new Date(agora.getTime() + 7 * 24 * 3600 * 1000), criadoEm: agora, ipSolicitacao: 'cenario-local',
    emitidoPor, codigoTentativas: 0, _class: 'com.example.demo.model.AuthToken' });
}

const alfa = clinica('cu-alfa', 'Clínica Alfa (conta única)');
const beta = clinica('cu-beta', 'Clínica Beta (conta única)');

vinculo(alfa, conta('dono.alfa@bokka.local'), 'dono.alfa@bokka.local', 'Dra. Alice Alfa', 'PROPRIETARIO');
const donoBeta = vinculo(beta, conta('dono.beta@bokka.local'), 'dono.beta@bokka.local', 'Dr. Bruno Beta', 'PROPRIETARIO');

const multi = conta('multi@bokka.local');
vinculo(alfa, multi, 'multi@bokka.local', 'Marina Multi', 'RECEPCIONISTA');
vinculo(beta, multi, 'multi@bokka.local', 'Marina Multi', 'SOCIO');

const sem = conta('semvinculo@bokka.local', { semVinculoAtivoDesde: agora });
vinculo(alfa, sem, 'semvinculo@bokka.local', 'Sérgio Sem Vínculo', 'RECEPCIONISTA', { ativo: false });

const bloqueada = conta('bloqueada@bokka.local', { password: null, senhaBloqueada: true });
const conviteBloqueada = vinculo(beta, null, 'bloqueada@bokka.local', 'Beatriz Bloqueada', 'RECEPCIONISTA',
  { password: null, statusConta: 'PENDENTE_ATIVACAO', emailConfirmado: false, emailConfirmadoEm: null });
db.users.updateOne({ _id: ObjectId(conviteBloqueada) }, { $unset: { contaId: '' } });
convite(conviteBloqueada, beta, CONVITES.bloqueada, donoBeta);

const existente = conta('existente@bokka.local');
vinculo(alfa, existente, 'existente@bokka.local', 'Eduardo Existente', 'RECEPCIONISTA');
const conviteExistente = vinculo(beta, null, 'existente@bokka.local', 'Eduardo Existente', 'RECEPCIONISTA',
  { password: null, statusConta: 'PENDENTE_ATIVACAO', emailConfirmado: false, emailConfirmadoEm: null });
db.users.updateOne({ _id: ObjectId(conviteExistente) }, { $unset: { contaId: '' } });
convite(conviteExistente, beta, CONVITES.existente, donoBeta);

print('Cenário conta única criado em ' + nomeDaBase + ': clínicas cu-alfa e cu-beta, '
  + db.contas.countDocuments({ email: { $in: EMAILS } }) + ' contas, '
  + db.users.countDocuments({ clinicaId: { $in: [alfa, beta] } }) + ' vínculos. Senha: Bokka#2026');

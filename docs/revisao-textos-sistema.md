# Revisão de textos do sistema (Fase 2)

**Autor:** Frontend · **Data:** 30/11/2026 · **Status:** levantamento concluído, nenhum código alterado
**Base:** `docs/pesquisa-completa-copywriting-nicho-odonto.md` (citada como "§")
**Código revisado:** `odonto-clinic-web/src`, commit `249da4c`

## Como foi feito

- Extraí os textos dos 126 arquivos `.ts`/`.tsx` pela árvore sintática do TypeScript (rótulos, dicas, placeholders, textos de leitor de tela, toasts e erros) e li a lista inteira. Os casos duvidosos foram conferidos no código.
- Caminhos relativos a `odonto-clinic-web/src/`, salvo quando indicado.
- **Fora do levantamento:** mensagens que vêm do backend (a tela repassa a `mensagem` da API), templates de e-mail, landing e esboços.
- Não abri o sistema no navegador: a revisão é do texto no código. Quebra de linha e espaço precisam ser vistos na implementação.
- **Justificativa:** "§" = apoiada na pesquisa. "Próprio" ou sem "§" = achado meu. A pesquisa não traz link por afirmação, então tratei as frases sobre concorrentes como diretriz.
- **Prioridade:** **A** = errado, engana ou expõe jargão técnico ao cliente. **B** = melhora clareza ou padroniza. **C** = polimento.

## Resumo

1. **"Auditoria" e "Agendamentos" já convivem com "Financeiro" e "Agenda".** O menu do celular usa os termos certos e o do computador não. A troca também unifica os dois.
2. **Configurações é a tela mais problemática.** Mostra "endpoint no backend", "roadmap", "POST JSON assinado com HMAC-SHA256", o endereço do servidor e campos de integrações que não funcionam.
3. **Há textos feitos para uma cliente específica.** "Dra. Tainah", "Como proprietária do consultório", "Usuária", "logada" e toda mensagem de paciente no feminino ("João foi inativada").
4. **Há textos que prometem o que o sistema não faz:** "Convide a equipe" (não envia convite), "Adicione documentos" (só aceita link), "Chamada de vídeo", "Fila de pacientes" e duas opções de aparência sem efeito.
5. **Planos, "logins", "robô", "DRE", "nos dois sentidos" e "depois dos 7 dias" não existem no frontend real** (seção 12). São dos esboços do Designer.
6. **Discordo de uma sugestão da pesquisa:** o toast "Agendamento confirmado." (item 4.1).

---

## 1. Navegação

| # | Onde | Texto atual | Recomendação | Justificativa | Prior. |
|---|---|---|---|---|---|
| 1.1 | `components/Sidebar.tsx:50` | `Auditoria` | **Financeiro** | §2.1 e §5: soa fiscal e punitivo. `BottomNav.tsx:18` já usa "Financeiro" para a mesma rota. | A |
| 1.2 | `components/Sidebar.tsx:44` | `Agendamentos` | **Agenda** | §2.1 e §5. `BottomNav.tsx:16` já usa "Agenda". | A |
| 1.3 | `components/Sidebar.tsx:48` | `Financeiro` (título do grupo) | Trocar junto com 1.1. **Recomendado:** juntar o item ao grupo "Administrativo", renomeado para **Gestão** | Com 1.1, o menu mostraria "FINANCEIRO > Financeiro". Muda a estrutura do menu: decisão do Wilson. | A |
| 1.4 | `components/Sidebar.tsx:34` | `Principal` | Remover o título do grupo | Próprio: grupo com um item só ("Início"); o título não informa nada. | C |
| 1.5 | `components/Sidebar.tsx:59` | `Usuários & Permissões` | **Usuários e permissões** | Próprio: "&" é estrangeirismo. §3.3 valida "usuários". | B |
| 1.6 | `pages/Usuarios.tsx:76` e `:199`; `components/RequirePermission.tsx:37`; `components/integracoes/GoogleCalendarCard.tsx:85` | `Usuários & Permissões` | **Usuários e permissões** | Mesmo motivo de 1.5; mudar os cinco pontos juntos. | B |
| 1.7 | `components/Sidebar.tsx:42` a `:44` | Ordem: Pacientes, Dentistas, Agendamentos | **Agenda, Pacientes, Dentistas** | §2.1 lista Agenda antes de Pacientes, e o celular já segue essa ordem. | C |

**Não mexer:** "Início", "Pacientes", "Dentistas", "Funcionários", "Estoque", "Convênios" e "Configurações". Todos seguem §2.1, menos "Convênios", que a pesquisa não cita e já é claro.

## 2. "Auditoria" fora do menu

Justificativa comum: §2.1 e §5.

| # | Onde | Texto atual | Recomendação | Prior. |
|---|---|---|---|---|
| 2.1 | `pages/financeiro/AuditoriaPage.tsx:378` | `Auditoria Financeira` (título) | **Financeiro** | A |
| 2.2 | `pages/financeiro/AuditoriaPage.tsx:380` | `Controle completo do fluxo de caixa da clínica: receitas, despesas e lucratividade.` | **O que entrou, o que saiu e quanto sobrou na clínica.** (§4.1: sem termo contábil) | B |
| 2.3 | `pages/estoque/EstoqueForm.tsx:156` | `Ao cadastrar, uma despesa será lançada automaticamente na Auditoria.` | **Ao cadastrar, a compra entra como despesa no Financeiro.** | A |
| 2.4 | `pages/estoque/EstoquePage.tsx:90` | `Despesa de R$ ${total.toFixed(2)} lançada na Auditoria.` | **Item cadastrado. Despesa de R$ 10,50 lançada no Financeiro.** Usar `formatCurrency`: hoje sai "R$ 10.50", com ponto. | A |
| 2.5 | `pages/odontograma/ProcedimentoQuickLaunch.tsx:126` | `1 cobrança será criada na Auditoria Financeira.` | **1 cobrança será criada no Financeiro.** | A |
| 2.6 | `pages/pacientes/PacienteProcedimentos.tsx:683` | `na Auditoria Financeira, a partir de` | **no Financeiro, a partir de** | A |
| 2.7 | `pages/Usuarios.tsx:58` | `Somente auditoria financeira.` | **Somente o Financeiro.** | A |
| 2.8 | `pages/Usuarios.tsx:75` | `Auditoria Financeira` (permissão) | **Financeiro** | A |
| 2.9 | `pages/Configuracoes.tsx:235` | `lança automaticamente na Auditoria` | Some com 6.1. Se o cartão ficar: **no Financeiro** | A |

- **Não trocar:** `pages/Privacidade.tsx:29` e `:93`, onde "auditoria" é registro de acessos (uso correto), nem o código `AUDITORIA_FINANCEIRA`, que é contrato com o backend (`PermissaoEnum.java`).
- **Rota:** `/financeiro/auditoria` aparece no endereço do navegador. Se trocar por `/financeiro`, manter redirecionamento e atualizar os links do menu e das notificações. É opcional.

## 3. "Agendamentos" fora do menu

Regra proposta: **"Agenda"** para a tela ou módulo; **"agendamento"** ou **"consulta"** para o registro. Não é troca em massa.

| # | Onde | Texto atual | Recomendação | Justificativa | Prior. |
|---|---|---|---|---|---|
| 3.1 | `pages/agenda/AgendaPage.tsx:119` | `Agendamentos` (título) | **Agenda** | §2.1 | A |
| 3.2 | `pages/Usuarios.tsx:67` | `Agendamentos` (permissão) | **Agenda** | Deve ter o nome do menu. | A |
| 3.3 | `pages/agenda/AgendaPage.tsx:121` | `para o dia selecionado` ("0 consultas para o dia selecionado") | **N consultas neste dia** | Próprio: mais curto. | C |
| 3.4 | `pages/Dashboard.tsx:256` | `Agendamentos hoje` | **Consultas hoje** | Próprio: a dica logo abaixo já diz "Consultas do dia" e o cartão ao lado é "Confirmadas". | B |
| 3.5 | `pages/pacientes/PacienteDetalhePage.tsx:378` e `pages/pacientes/PacienteDetalheModal.tsx:255` | `Agendamentos` (seção da ficha) | **Consultas** | Próprio: a mesma tela usa "Próxima consulta". | C |

**Manter:** `components/GlobalSearch.tsx:32`, `lib/produtividade.ts:56` e o botão "Novo agendamento" (recomendado em §2.4).

## 4. Agenda: toasts, status e textos

| # | Onde | Texto atual | Recomendação | Justificativa | Prior. |
|---|---|---|---|---|---|
| 4.1 | `pages/agenda/AgendaPage.tsx:95` e `pages/Dashboard.tsx:205` | `Agendamento criado.` | **Consulta agendada.** | §5 oferece duas opções. Não usar "Agendamento confirmado.": a consulta nasce como "Agendado", e "Confirmado" é outro status (§2.2). A recepção entenderia que o paciente já confirmou. | A |
| 4.2 | `pages/agenda/AgendaPage.tsx:92` | `Agendamento atualizado.` | **Consulta atualizada.** | Acompanha 4.1. | C |
| 4.3 | `pages/agenda/AgendaPage.tsx:105` | `Agendamento excluído.` | **Consulta excluída da agenda.** | Acompanha 4.1. | C |
| 4.4 | `pages/agenda/AgendaPage.tsx:298` | `Esta ação não pode ser desfeita. O agendamento será removido definitivamente.` | **A consulta sai da agenda e não pode ser recuperada. Se o paciente desmarcou ou faltou, altere o status em vez de excluir.** | §2.2: "Faltou" alimenta a recuperação de faltosos, e essa informação se perde ao excluir. | B |
| 4.5 | `pages/agenda/AgendaPage.tsx:189` e `:190` | `Nenhum agendamento para esta data` / `Escolha outro dia ou crie um novo agendamento.` | **Nenhuma consulta neste dia** / **Clique em "Novo agendamento" para marcar a primeira.** | §2.4: estado vazio que conduz à ação. | C |
| 4.6 | `pages/agenda/AgendamentoForm.tsx:333` | `Criar agendamento` | **Agendar consulta** | §2.4: verbo claro com substantivo. | B |
| 4.7 | `pages/agenda/AgendaPage.tsx:281` | `Ajuste horários, dentista ou status.` | **Altere horário, dentista ou status.** | Próprio. | C |
| 4.8 | `pages/agenda/AgendamentoForm.tsx:291` | `Paciente conveniado — o valor e parcelamento serão cobrados via convênio.` | **Paciente de convênio: a cobrança é feita pelo convênio.** | Próprio. Mesmo aviso, com outras redações, em 9.10. | B |
| 4.9 | `pages/agenda/AgendamentoForm.tsx:84` e `:87` | `Retorno / Reavaliação`, `Urgência / Emergência` | **Retorno**, **Urgência** | §4.1: a recepção precisa de velocidade. Validar com um dentista, pois urgência e emergência têm sentidos clínicos distintos. | C |
| 4.10 | `pages/agenda/AgendamentoForm.tsx:110` e `components/ui/Badge.tsx:50` | `Realizado` | Manter por ora. Opção: **Concluído** | §2.2 usa "Finalizado / Concluído", mas "Realizado" é claro e os gráficos usam "Consultas realizadas". Só trocar tudo junto. | C |
| 4.11 | `pages/agenda/AgendamentoForm.tsx:108` a `:112` | Faltam os status Aguardando e Em atendimento | Registrar como funcionalidade futura | §2.2. Não é texto: o `StatusAgendamentoEnum` do backend só tem cinco valores. | Fora |
| 4.12 | `components/NotificationsPanel.tsx:187` e `:188` | `Novo agendamento` / `Consulta agendada` | **Consulta agendada** / nome do paciente, se o dado estiver disponível | Próprio: título e descrição dizem a mesma coisa. | C |

## 5. Textos de uma cliente específica e gênero

| # | Onde | Texto atual | Recomendação | Justificativa | Prior. |
|---|---|---|---|---|---|
| 5.1 | `pages/Dashboard.tsx:244` | `Dra. Tainah` (quando o usuário não tem nome) | Só a saudação: **Bom dia** | Próprio: outra clínica veria o nome de uma cliente real. | A |
| 5.2 | `pages/Registro.tsx:114` | `Dra. Tainah Borges` (exemplo no cadastro) | **Ex.: Ana Souza** | Próprio: nome real na tela pública. | A |
| 5.3 | `pages/Perfil.tsx:138` | `Como proprietária do consultório, você pode trocar sua foto e a de qualquer dentista ou funcionário na ficha dele.` | **Atualize sua foto e seus dados de acesso.** | Próprio: aparece para todo cargo, inclusive recepção. | A |
| 5.4 | `pages/Perfil.tsx:293` | `Você continuará logada com este e-mail — o token será renovado.` | **Você continua conectado e passa a entrar com este e-mail.** | §4.1: "token" é tecniquês. Feminino fixo. | A |
| 5.5 | `components/Header.tsx:59` e `:85` | `Usuária` | **Usuário** (como em `Header.tsx:62`) ou o e-mail | Próprio. | A |
| 5.6 | `pages/pacientes/PacientesPage.tsx:100` | `${paciente.nomeCompleto} atualizada.` | **Cadastro de {nome} atualizado.** | Próprio: "João atualizada". §2.4 pede frase humana. | A |
| 5.7 | `pages/pacientes/PacientesPage.tsx:103` | `${paciente.nomeCompleto} cadastrada.` | **Paciente cadastrado: {nome}.** | Idem. | A |
| 5.8 | `pages/pacientes/PacientesPage.tsx:114` | `${alvo.nomeCompleto} foi inativada.` | **Cadastro de {nome} inativado.** | Idem. | A |
| 5.9 | `pages/pacientes/PacientesPage.tsx:119` | `${alvo.nomeCompleto} reativada.` | **Cadastro de {nome} reativado.** | Idem. | A |
| 5.10 | `pages/pacientes/PacienteDetalhePage.tsx:113` e `pages/odontograma/OdontogramaPacientePage.tsx:305` | `Paciente não encontrada` | **Paciente não encontrado** (como em `PacienteDetalheModal.tsx:125`) | Padronizar com o resto do sistema. | B |
| 5.11 | `pages/pacientes/PacienteDetalhePage.tsx:117` | `A paciente pedida não existe ou foi removida.` | **Este cadastro não existe ou foi removido.** | Idem. | B |
| 5.12 | `components/odontograma/MarcarNoOdontogramaModal.tsx:129` | `Não foi possível carregar os odontogramas da paciente.` | **Não foi possível carregar os odontogramas deste paciente.** | Idem. | B |
| 5.13 | `pages/odontograma/OdontogramaPacientePage.tsx:639` | `Registre a primeira avaliação clínica desta paciente.` | **Registre a primeira avaliação deste paciente.** | Idem. | B |
| 5.14 | `pages/pacientes/PacienteProcedimentos.tsx:519`, `:577` e `:582` | `da paciente`, `A paciente ainda não tem odontograma` | **do paciente**, **O paciente ainda não tem odontograma** | Idem. | B |
| 5.15 | `components/odontograma/MarcarNoOdontogramaModal.tsx:145` | `Esta paciente ainda não tem odontograma.` | Ver 8.1 | Idem. | B |

## 6. Configurações e integrações

| # | Onde | Texto atual | Recomendação | Justificativa | Prior. |
|---|---|---|---|---|---|
| 6.1 | `pages/Configuracoes.tsx:193` (bloco até a linha 267) | `Integrações & Webhooks`: Asaas, InfinitePay / Cielo LIO e Webhook genérico, com campos de chave | **Ocultar o bloco** até funcionar. Se ficar, só uma linha: **Em breve: cobrança por Pix, boleto e cartão**, sem campos | §4.1: o dentista rejeita APIs e webhooks. §5: Asaas só como selo de parceiro. O próprio texto diz que nada está ativo, e a tela pede chaves que guarda no navegador. | A |
| 6.2 | `pages/Configuracoes.tsx:208` | `A ativação real acontece quando implementarmos o endpoint no backend (roadmap na próxima leva).` | Some com 6.1. Se ficar: **Estas integrações ainda não estão disponíveis.** | Recado interno visível ao cliente. | A |
| 6.3 | `pages/Configuracoes.tsx:228`, `:248` e `:267` | `Ambiente sandbox recomendado`, `POST /webhooks/infinity-pay (a implementar)`, `POST JSON assinado com HMAC-SHA256` | Remover | §4.1 | A |
| 6.4 | `pages/Configuracoes.tsx:100` | `Configurações de integração salvas localmente.` | Some com 6.1 | "Localmente" é jargão. | A |
| 6.5 | `pages/Configuracoes.tsx:276`, `:283`, `:287` e `:293` | `Ambiente`, `Bokka · instância padrão`, `Backend` (mostra o endereço da API), `Versão do frontend` | **Remover o bloco.** Se precisar da versão para suporte, uma linha: **Bokka · versão 0.1.0** | §4.1. "Consultório: Bokka · instância padrão" é texto fixo, errado para todo cliente. | A |
| 6.6 | `pages/Configuracoes.tsx:173` | `Reduz espaçamentos em tabelas e listas — ainda em preparação.` | **Ocultar a opção** | O botão liga e nada muda. | A |
| 6.7 | `pages/Configuracoes.tsx:179` e `:180` | `Semana começa na segunda` / `Calendários mostram segunda como primeiro dia.` | **Ocultar a opção** ou implementar | `weekStartMonday` só é usado em `Configuracoes.tsx`; nenhum calendário lê. | A |
| 6.8 | `pages/Configuracoes.tsx:111` | `Personalize o comportamento do sistema e conecte a Bokka com serviços externos.` | **Escolha suas notificações e conecte sua agenda do Google.** | Diz o que de fato há na tela. | B |
| 6.9 | `pages/Configuracoes.tsx:167` | `Ajustes visuais e de fluxo aplicados na sua sessão.` | Some se 6.6 e 6.7 forem ocultadas | "Sessão" é jargão. | B |
| 6.10 | `pages/Configuracoes.tsx:136` | `Consultas criadas ou alteradas.` | **Consultas marcadas na agenda.** | Próprio: o painel só gera "Novo agendamento" e não distingue alteração. | B |
| 6.11 | `components/integracoes/GoogleCalendarCard.tsx:46`, `:52`, `:67`, `:85`, `:90`, `:97`, `:304`, `:369`; `lib/googleCalendar.ts:115`, `:149`; `pages/Configuracoes.tsx:316`; `pages/Usuarios.tsx:78`, `:422`, `:630`, `:637`, `:664` | `Google Calendar` | **Google Agenda** | §5. É o nome do produto no Brasil. **Não** trocar sozinho em Termos e Privacidade: ver 11.2. | B |
| 6.12 | Cerca de 20 ocorrências em `GoogleCalendarCard.tsx` e `googleCalendar.ts`, mais `pages/Configuracoes.tsx:111` e `:194` | `a Bokka` | **o Bokka**, **do Bokka**, **no Bokka** | Login, e-mail, Termos e Privacidade usam o masculino. | B |
| 6.13 | `components/integracoes/GoogleCalendarCard.tsx:90` | `ainda não está disponível neste ambiente. Assim que for configurada, o botão de conectar aparece aqui.` | **A conexão com o Google Agenda ainda não está disponível.** | "Ambiente" é jargão. | B |
| 6.14 | `components/integracoes/GoogleCalendarCard.tsx:193` | `O endereço de autorização recebido não é seguro. Avise o suporte.` | **Por segurança, não abrimos a conexão com o Google. Avise o suporte.** | Diz o que aconteceu, sem jargão. | C |
| 6.15 | `lib/googleCalendar.ts:56` e `:60` | `Erro de autenticação` / `O Google recusou a autenticação desta conexão.` | **Conexão recusada pelo Google** / **O Google recusou esta conexão.** | Jargão. | B |
| 6.16 | `lib/googleCalendar.ts:14` e `:19` | `Exige um usuário vinculado a um dentista ativo.` / `serve pra quem organiza a agenda de todo mundo (ex: recepção)` | **Seu usuário precisa estar ligado a um dentista ativo.** / **Para quem organiza a agenda de todos, como a recepção.** | O código marca esse texto como provisório. | B |
| 6.17 | `lib/googleCalendar.ts:25` | `Peça ao proprietário para liberar "Todos os agendamentos da clínica" para você.` | **Peça ao proprietário para liberar "Agenda completa da clínica" para você.** | Cita uma opção que não existe com esse nome; o nome real está na linha 17. | A |
| 6.18 | `pages/Usuarios.tsx:637` e `:668` | `mudar o escopo do Google Calendar` / `O escopo acima define` | **mudar quais consultas vão para o Google Agenda** / **A opção acima define** | Jargão. | B |

**Sobre "Sincroniza nos dois sentidos" (§5):** a frase não existe no sistema. O cartão explica por extenso o que vai e o que volta (`GoogleCalendarCard.tsx:153` e `:158`), o que é mais honesto: excluir no Google não cancela a consulta no Bokka. Manter a explicação.

## 7. Financeiro

Hoje o mesmo lançamento se chama "receita", "cobrança" e "conta". Regra proposta: **receita / despesa** para o lançamento, **cobrança** para o que o paciente deve, **Contas a receber / Contas a pagar** para as listas.

| # | Onde | Texto atual | Recomendação | Justificativa | Prior. |
|---|---|---|---|---|---|
| 7.1 | `pages/financeiro/ContaReceberForm.tsx:183` | `Criar conta` | **Salvar receita** | Parece "criar conta no sistema". Abre por "Nova receita" e termina em "Receita registrada.". | A |
| 7.2 | `pages/financeiro/ContaPagarForm.tsx:201` | `Criar despesa` | **Salvar despesa** | Par de 7.1. | B |
| 7.3 | `pages/financeiro/ContaReceberForm.tsx:84` | `Não foi possível salvar a conta.` | **Não foi possível salvar a receita.** | Par de 7.1. | B |
| 7.4 | `pages/financeiro/PagamentoModal.tsx:68` | `Registrar` | **Registrar pagamento** | §2.4: verbo com substantivo. | B |
| 7.5 | `pages/financeiro/PagamentoModal.tsx:39` | `Valor não pode passar o saldo restante` | **O valor não pode ser maior que o restante** | Gramática. | B |
| 7.6 | `pages/financeiro/PagamentoModal.tsx:108` | `Você pode receber o valor total ou parcelas. O status muda automaticamente.` | **Pode ser o valor total ou só uma parte.** | "Parcelas" confunde com o parcelamento do lançamento. | B |
| 7.7 | `pages/financeiro/AuditoriaPage.tsx:793` e `:874` | `Quitar` | **Dar baixa** | §2.4 cita "Dar Baixa". | C |
| 7.8 | `pages/financeiro/AuditoriaPage.tsx:345` e `:348` | `Despesa quitada.` / `Erro ao quitar despesa.` | **Pagamento da despesa registrado.** / **Não foi possível dar baixa na despesa.** | Par de 7.7. | C |
| 7.9 | `pages/financeiro/AuditoriaPage.tsx:325` | `Pagamento de ${formatCurrency(valor)} registrado.` | Manter; opção: **... registrado no caixa.** | Já segue §2.4. | C |
| 7.10 | `pages/financeiro/AuditoriaPage.tsx:506` e `:709` | `Contas a Receber`, `Contas a Pagar` | **Contas a receber**, **Contas a pagar** | O resto da tela usa só a inicial maiúscula. | C |
| 7.11 | `pages/financeiro/AuditoriaPage.tsx:998` | `Vencimentos e cobranças a vigiar` | **O que vence ou precisa ser cobrado** | "Vigiar" tem o mesmo tom policial de "Auditoria". | B |
| 7.12 | `pages/financeiro/AuditoriaPage.tsx:1163` | `Lucro líquido` | **Lucro do mês** | §3.3: evitar termo contábil. | B |
| 7.13 | `components/fluxo/FluxoCaixaCard.tsx:89`, `:116`, `:164`; `components/fluxo/GraficoFluxoCaixa.tsx:45`; `lib/fluxoCaixa.ts:78`, `:80`, `:112`, `:118` | `Lucro líquido` | **Lucro** | Trocar junto com 7.12; os dois últimos vão para os arquivos exportados. | B |
| 7.14 | `pages/financeiro/AuditoriaPage.tsx:1191` | `Receita − despesa do mês` / `Despesas superaram receita` | **O que entrou menos o que saiu no mês** / **As despesas passaram das receitas** | §4.1 | C |
| 7.15 | `pages/financeiro/AuditoriaPage.tsx:1230` e `:1234` | `Caixa disponível` / `Saldo total em caixa da clínica · soma cumulativa de todas as receitas pagas menos todas as despesas quitadas.` | **Saldo em caixa** / **Tudo o que já foi recebido menos tudo o que já foi pago.** | §4.1. "Disponível" sugere conta bancária, e o número vem só dos lançamentos. | A |
| 7.16 | `pages/financeiro/AuditoriaPage.tsx:1279` e `:1283` | `Investimento em estoque` / `Valor total imobilizado em materiais no depósito.` | **Valor em estoque** / **Quanto valem os materiais que você tem hoje.** | "Imobilizado" é termo contábil. | B |
| 7.17 | `pages/financeiro/AuditoriaPage.tsx:1308` e `pages/Dashboard.tsx:489` | `em falta` | **com estoque baixo** | Conta itens no mínimo ou abaixo, não os zerados. As notificações já dizem "Estoque baixo". | A |
| 7.18 | `pages/Dashboard.tsx:275` e `:285` | `Receita mês`, `Pendente` | **Recebido no mês**, **A receber** | O cálculo soma só contas pagas. O mesmo dado se chama "Receita do mês" e "Saldo a receber" no Financeiro (`AuditoriaPage.tsx:456` e `:475`): unificar. | B |
| 7.19 | `lib/produtividade.ts:131` | `Faturamento` (descrito como "Valor recebido") | **Recebido** | Faturamento não é recebimento. Mesmo termo de 7.18. Trocar também `:140`, que vai para a planilha. | B |
| 7.20 | `lib/produtividade.ts:145` | `Ticket médio` | **Valor médio por paciente** | Jargão; a descrição já é "Recebido por paciente que pagou". Trocar também `:153` e `:154`. | C |
| 7.21 | `pages/financeiro/ContaPagarForm.tsx:144` e `pages/financeiro/ContaReceberForm.tsx:124` | `Dia de pagamento (1º vencimento)` | **Primeiro vencimento** | Não é quando foi pago. O formulário de despesa tem também "Data de pagamento" (`ContaPagarForm.tsx:181`). | B |
| 7.22 | `pages/financeiro/ContaPagarForm.tsx:133` | `Ex.: Energisa Sergipe` | **Ex.: companhia de energia** | Exemplo regional; o produto é nacional. | C |
| 7.23 | `components/NotificationsPanel.tsx:171` | `Cobrança quitada por paciente` | **Pagamento de paciente** | Próprio. | C |

## 8. Odontograma e prontuário

| # | Onde | Texto atual | Recomendação | Justificativa | Prior. |
|---|---|---|---|---|---|
| 8.1 | `components/odontograma/MarcarNoOdontogramaModal.tsx:145` | `Ao vincular, criamos um odontograma mínimo agora e marcamos o dente nele, sem sair daqui.` | **Este paciente ainda não tem odontograma. Vamos criar um agora com este dente marcado.** | "Odontograma mínimo" é termo interno. | B |
| 8.2 | `pages/pacientes/PacienteProcedimentos.tsx:561` | `será criado um odontograma mínimo e o dente` | **Ao salvar, um odontograma será criado com o dente {n} marcado.** | Idem. | B |
| 8.3 | `components/odontograma/MarcarNoOdontogramaModal.tsx:184` | `O sistema decide; se o procedimento já tem vínculo, vale o dele.` | **Usa o mais recente. Se o procedimento já está em um odontograma, continua nele.** | Confuso. | B |
| 8.4 | `components/odontograma/MarcarNoOdontogramaModal.tsx:216` | `Marque um por vez: este fluxo vincula um dente.` | **Marque um dente por vez.** | "Este fluxo" é fala de desenvolvedor. | B |
| 8.5 | `pages/pacientes/PacienteProcedimentos.tsx:240` | `Vinculado ao odontograma` / `Sem vínculo com o odontograma` | **No odontograma** / **Fora do odontograma** | O botão ao lado já diz "Marcar no odontograma". | C |
| 8.6 | `pages/pacientes/PacienteProcedimentos.tsx:520` | `Sem vínculo com o odontograma. Nada é vinculado sem você escolher.` | **Ainda não está no odontograma.** | A segunda frase responde a uma dúvida que o usuário não tem. | C |
| 8.7 | `components/odontograma/PainelDente.tsx:155` | `vale para o dente todo: faces não se aplicam e não são enviadas.` | **vale para o dente todo, sem escolha de faces.** | "Enviadas" é fala de API. | B |
| 8.8 | `pages/odontograma/OdontogramaPacientePage.tsx:518` | `Registros imutáveis` | **Avaliações salvas não podem ser alteradas** | "Imutável" é jargão. | B |
| 8.9 | `pages/odontograma/OdontogramaPacientePage.tsx:454` | `Selecione um dente primeiro pra marcar faces.` | **Selecione um dente para marcar as faces.** | Ver 10.3. | C |
| 8.10 | `pages/odontograma/OdontogramaPacientePage.tsx:495` | `Salvar` | **Salvar odontograma** | §2.4. Conferir o espaço no celular. | C |
| 8.11 | `pages/odontograma/OdontogramaPacientePage.tsx:489` | `Limpar` | **Limpar marcações** | Apaga o trabalho feito; o rótulo deve dizer o quê. | B |
| 8.12 | `pages/odontograma/OdontogramaPacientePage.tsx:216` | `Odontograma salvo. Agora você pode vincular procedimentos.` | **Odontograma salvo. Agora você pode lançar procedimentos.** | §2.4 usa "Odontograma salvo." e "Lançar Procedimento". A linha 241 já usa "lançar". | C |
| 8.13 | `pages/odontograma/OdontogramaPacientePage.tsx:562` | `proc.` | **procedimento(s)** por extenso | Abreviação sem necessidade. | C |
| 8.14 | `lib/odontogramaGeom.ts:273` e `:287` | `Endodontia` | **Canal** ou **Canal (endodontia)** | §2.3 lista "Canal / Endodontia". Validar com dentista e com o padrão USP adotado. | C |
| 8.15 | `pages/pacientes/PacienteProcedimentos.tsx:500` e `:437` | `Um dente, código FDI. Ou clique nele no arco abaixo.` / `Informe um único dente com código FDI válido (ex.: 36).` | **Número do dente (ex.: 36) ou clique nele no desenho abaixo.** / **Informe o número de um dente válido (ex.: 36).** | O exemplo basta. | B |
| 8.16 | `pages/pacientes/PacienteProcedimentos.tsx:721` e `:146` | `Cadastrar procedimento` / `Procedimento cadastrado.` | **Lançar procedimento** / **Procedimento lançado.** | §2.4. O odontograma já usa "Lançar". | B |
| 8.17 | `pages/pacientes/PacienteProcedimentos.tsx:186` | `Adicionar` | **Lançar procedimento** | §2.4: verbo com substantivo. | B |
| 8.18 | `pages/pacientes/PacienteProcedimentos.tsx:201` | `Registre procedimentos realizados neste paciente.` | **Lance os procedimentos planejados ou realizados.** | O status pode ser "Orçado" ou "Agendado", não só realizado. | B |
| 8.19 | `pages/pacientes/PacienteProcedimentos.tsx:609` | `N. de sessões` | **Número de sessões** | Próprio. | C |
| 8.20 | `pages/pacientes/PacienteProcedimentos.tsx:654` | `As parcelas subsequentes vencem 1 mês depois cada.` | **As próximas parcelas vencem uma por mês.** | Próprio. | C |
| 8.21 | `pages/pacientes/PacienteDetalhePage.tsx:462` e `pages/pacientes/PacienteDetalheModal.tsx:339` | `Prontuário`, seguido do final do código interno do cadastro | Mostrar o número do prontuário ou trocar o rótulo para **Código** | O número real já aparece acima, no mesmo cartão: dois "prontuários" diferentes. | A |

## 9. Cadastros: pacientes, equipe, convênios, estoque e documentos

| # | Onde | Texto atual | Recomendação | Justificativa | Prior. |
|---|---|---|---|---|---|
| 9.1 | `pages/pacientes/PacienteDetalheModal.tsx:391` e `:396` | `Ultimo registro`, `Sem historico` | **Último registro**, **Sem histórico** | Acentuação. | A |
| 9.2 | `pages/dentistas/DentistaDetalheModal.tsx:38`, `:45`, `:46`, `:320` | `Clinico Geral`, `Protese`, `Estetica` | **Clínico geral**, **Prótese**, **Estética** | Acentuação, já correta em `DentistasPage.tsx`. | A |
| 9.3 | `pages/pacientes/PacienteDetalhePage.tsx:168` | `Fila de pacientes` | **Lista de pacientes** | §2.2: fila lembra sala de espera; aqui é a lista geral. | A |
| 9.4 | `pages/pacientes/PacienteDetalhePage.tsx:184`, `:185`, `:186` | `Todos`, `Antigos`, `Recentes` | **De A a Z**, **Mais antigos**, **Mais recentes** | São ordenações. "Recentes" hoje ordena por nome, igual a "Todos" (linha 69): precisa de correção de código. | A |
| 9.5 | `pages/pacientes/PacienteDetalhePage.tsx:286` e `pages/pacientes/PacienteDetalheModal.tsx:164` | `Chamada de vídeo` | Remover ou **Abrir Google Meet** | O link abre uma reunião nova com o e-mail no endereço; nada no nosso código convida o paciente. | A |
| 9.6 | `pages/pacientes/PacienteDocumentos.tsx:297` | `URL do arquivo` | **Link do arquivo** | §4.1 | A |
| 9.7 | `pages/pacientes/PacienteDocumentos.tsx:137` e `:219` | `Adicione documentos como radiografias, contratos e laudos.` / `Registre um novo arquivo para este paciente.` | **Guarde aqui os links de radiografias, contratos e laudos.** / **Informe o link do arquivo.** | O formulário não envia arquivo. | A |
| 9.8 | `pages/pacientes/PacienteDocumentos.tsx:122` e `:307` | `Adicionar` / `Registrar documento` | **Adicionar documento** nos dois | §2.4 e consistência. | B |
| 9.9 | `pages/pacientes/PacientesPage.tsx:182` | `Comece adicionando o primeiro paciente da clínica.` | **Cadastre o primeiro paciente da sua clínica.** | §3.3: "sua clínica". Vale também para `DentistasPage.tsx:248`, `FuncionariosPage.tsx:234` e `ConveniosPage.tsx:796`. | C |
| 9.10 | `pages/odontograma/ProcedimentoQuickLaunch.tsx:114` e `pages/pacientes/PacienteProcedimentos.tsx:692` | `Paciente conveniado — cobrança será feita via convênio, sem valor aqui.` / `Este paciente é conveniado — cobrança será feita via convênio, sem valor ou parcelamento aqui.` | **Paciente de convênio: a cobrança é feita pelo convênio.** | Com 4.8, são três redações do mesmo aviso. | B |
| 9.11 | `pages/odontograma/ProcedimentoQuickLaunch.tsx:127` e `:145` | `Opcional — deixe em branco pra lançar sem cobrança.` / `Editar pagamento detalhado / parcelar` | **Opcional. Deixe em branco para lançar sem cobrança.** / **Parcelar ou detalhar o pagamento** | Clareza. | C |
| 9.12 | `pages/funcionarios/FuncionariosPage.tsx:169` | `Cadastro e gerenciamento da equipe administrativa e auxiliar.` | **Recepção, auxiliares e administrativo da sua clínica.** | §2.1: vocabulário da clínica. | C |
| 9.13 | `pages/dentistas/DentistasPage.tsx:183` e `pages/convenios/ConveniosPage.tsx:722` | `Cadastro e gerenciamento do quadro de dentistas.` / `Cadastro e gerenciamento dos convênios odontológicos.` | **Dentistas que atendem na sua clínica.** / **Convênios que sua clínica atende.** | Mesmo motivo. | C |
| 9.14 | `pages/funcionarios/FuncionarioDetalheModal.tsx:402` | `Atualize os dados do colaborador.` | **Atualize os dados do funcionário.** | Único uso de "colaborador". | C |
| 9.15 | `pages/Usuarios.tsx:202` e `:241` | `Convide dentistas, recepcionistas, sócios e defina quais módulos cada um pode acessar.` / `Convide a equipe pra dividir tarefas com as permissões certas.` | **Crie o acesso da sua equipe e escolha o que cada pessoa pode ver.** / **Crie o acesso da sua equipe e defina o que cada um pode fazer.** | Na tela não há convite: o dono define e-mail e senha. | A |
| 9.16 | `pages/Usuarios.tsx:348` | `Um convite direto — o usuário loga com o e-mail e senha que você definir.` | **A pessoa entra com o e-mail e a senha que você definir aqui.** | Idem. "Loga" é jargão (§3.3). | A |
| 9.17 | `pages/Usuarios.tsx:53` | `Controle total. Único, não pode ser criado.` | **Dono da conta, com acesso a tudo.** | Expõe regra interna do sistema. | B |
| 9.18 | `pages/Usuarios.tsx:54` | `Mesmo poder do proprietário — acesso a tudo.` | **Acesso a tudo, como o proprietário.** | Tom. | C |
| 9.19 | `pages/Usuarios.tsx:55` e `:60` | `Gerencia a clínica exceto configurações críticas.` / `Apoio clínico ao dentista + estoque.` | **Gerencia a clínica,** com a exceção real descrita / **Apoio ao dentista e estoque.** | "Críticas" não diz o quê. Confirmar a exceção com o Backend. | B |
| 9.20 | `pages/Usuarios.tsx:64` e `:72` | `Início (Dashboard)`, `Funcionários (RH)` | **Início**, **Funcionários** | Nome igual ao do menu. | B |
| 9.21 | `pages/Usuarios.tsx:574` e `:575` | `Permissões customizadas — não usam o padrão do cargo.` / `Usando o pacote padrão do cargo selecionado.` | **Permissões personalizadas para esta pessoa.** / **Permissões padrão deste cargo.** | Anglicismo. | B |
| 9.22 | `components/Header.tsx:20`, `pages/Perfil.tsx:21` e `pages/Usuarios.tsx:48` | `Estoquista` / `Responsável pelo estoque` | **Responsável pelo estoque** nos três | Dois nomes para o mesmo cargo. | B |
| 9.23 | `components/Header.tsx:14`, `:15`; `pages/Perfil.tsx:15`, `:16`; `pages/funcionarios/FuncionarioForm.tsx:62` | `Proprietário(a) — controle total`, `Sócio(a) — controle` | **Proprietário(a)**, **Sócio(a)** | No cabeçalho, o cargo basta; a permissão é explicada em Usuários. | C |
| 9.24 | `pages/estoque/EstoquePage.tsx:132` e `:367` | `Controle de insumos, materiais e medicamentos.` / `Preencha os dados para cadastrar um novo insumo.` | **Materiais e medicamentos, com aviso de reposição.** / **Preencha os dados do material.** | §2.1 descreve como "materiais de consumo e alerta de reposição". | C |
| 9.25 | `pages/estoque/EstoquePage.tsx:92` | `Item cadastrado. (Falha ao lançar despesa automática)`, em toast de sucesso | Toast de **aviso**: **Item cadastrado, mas a despesa não foi lançada. Registre no Financeiro.** | O erro passa despercebido e o caixa fica errado. | A |
| 9.26 | `pages/Dashboard.tsx:502` e `:504` | `Tudo em dia` / `Nenhum item cadastrado no estoque.` | **Estoque vazio** / **Cadastre o primeiro material para receber avisos de reposição.** | "Tudo em dia" em verde, sem nenhum item, é falso. §2.4. | A |
| 9.27 | `pages/Dashboard.tsx:338` | `Clique em qualquer dia do calendário ao lado para marcar uma consulta.` | **Escolha um dia no calendário para marcar uma consulta.** | No celular o calendário não fica ao lado. | B |
| 9.28 | `pages/Dashboard.tsx:603` e `:605` | `Sem cards para exibir` / `Seu cargo atual não tem permissão para nenhum dos módulos exibidos aqui. Use o menu ao lado` | **Nada para mostrar aqui** / **Use o menu para abrir as áreas do seu acesso.** | "Cards" e "módulos" são jargão. | B |
| 9.29 | `components/RequirePermission.tsx:37` | `Seu perfil atual não tem permissão para acessar este módulo.` | **Seu acesso não inclui esta área. Peça ao proprietário para liberar em Usuários e permissões.** | Jargão; mais curto. | B |
| 9.30 | `pages/Perfil.tsx:145`, `:157`, `:158` | `Aparece na sidebar, no topo e em toda ação sua no sistema.` / `Clique na foto (ou no ícone de câmera) pra enviar uma nova imagem.` / `A foto é reduzida pra 512px e otimizada automaticamente antes de salvar.` | **Aparece no topo do sistema.** / **Clique na foto para trocar.** / remover a terceira | "Sidebar" e "512px" são jargão. O menu lateral não mostra foto. | B |
| 9.31 | `pages/dentistas/DentistaForm.tsx:184`, `pages/funcionarios/FuncionarioForm.tsx:143` e `pages/pacientes/PacienteForm.tsx:210` | `Clique no avatar para alterar.` / `Nova foto selecionada — será salva ao confirmar.` | **Clique na foto para trocar.** / **Nova foto selecionada. Ela será salva junto com o cadastro.** | "Avatar" é jargão. | C |
| 9.32 | `lib/profilePhotos.ts:88` | `Falha ao processar imagem.` | **Não foi possível usar esta imagem. Tente outra.** | Ver 10.2. Vale também para `components/ui/Avatar.tsx:112`. | C |
| 9.33 | `pages/convenios/ConveniosPage.tsx:420` e `:871` | `Website`, `Vig.` | **Site**, **Vigência até** | Anglicismo e abreviação obscura. | C |
| 9.34 | `pages/convenios/ConveniosPage.tsx:62`, `:76`, `:79`, `:96` | `Canal Unirradicular`, `Implante`, `PPR`, `Rx Periapical` | Usar a lista única de `lib/procedimentoLabels.ts` | Mesmo procedimento com nomes diferentes: em outras telas é "Tratamento de Canal (Uni)". | B |
| 9.35 | `lib/procedimentoLabels.ts:10`, `:11`, `:12` | `Tratamento de Canal (Uni)`, `Tratamento de Canal (Bi)`, `Tratamento de Canal (Multi)` | **Tratamento de canal (unirradicular)** e equivalentes | Por extenso, para a recepção. A lista está copiada também em `lib/utils.ts`, `AgendamentoForm.tsx` e `ConveniosPage.tsx`: mudar as quatro ou unificar. | B |
| 9.36 | `pages/dentistas/DentistaForm.tsx:231` | `CRO — UF` | **UF do CRO** | Clareza. | C |
| 9.37 | `pages/cadastros/PendenciasPage.tsx:102` | `dados inválidos (CPF, CNPJ, CRO, telefone ou CEP). Nada é bloqueado, mas vale corrigir.` | **dados para conferir (CPF, CNPJ, CRO, telefone ou CEP). Você pode continuar usando o sistema normalmente.** | Tom mais tranquilo. | C |

## 10. Erros, plural e estilo geral

| # | Onde | Texto atual | Recomendação | Justificativa | Prior. |
|---|---|---|---|---|---|
| 10.1 | `lib/api.ts:108` | `return this.message` | Trocar por **Não foi possível concluir. Tente novamente.** | Se a API responder 4xx sem `mensagem`, o usuário vê o texto em inglês do Axios ("Request failed with status code 404"). | A |
| 10.2 | 31 mensagens (lista abaixo) | "Erro ao inativar.", "Erro ao excluir.", "Erro ao salvar." | **Não foi possível inativar o dentista. Tente de novo.** (sempre dizer o quê) | §2.4: frases humanas. O sistema já usa "Não foi possível" em muitos pontos. | B |
| 10.3 | `lib/googleCalendar.ts:19`, `pages/Dashboard.tsx:382`, `pages/odontograma/OdontogramaPacientePage.tsx:454`, `pages/odontograma/ProcedimentoQuickLaunch.tsx:127`, `pages/Perfil.tsx:157`, `:158`, `:338`, `pages/Usuarios.tsx:241`, `:548` | `pra` | **para** | Tom informal só nesses nove pontos. | B |
| 10.4 | `pages/Dashboard.tsx:382` | `dias com consultas · clique pra agendar` ("1 dias") | **1 dia com consulta** / **N dias com consultas** | Plural. | B |
| 10.5 | `pages/odontograma/OdontogramaPacientePage.tsx:485`, `:557`, `:655` | `dentes` ("1 dentes") | Tratar o singular | Plural. | B |
| 10.6 | `pages/pacientes/PacienteDetalhePage.tsx:493` e `pages/pacientes/PacienteDetalheModal.tsx:375` | `registros` ("1 registros") | Tratar o singular | Plural. | B |
| 10.7 | `pages/Usuarios.tsx:288` | `ativas` ("1 permissão ativas") | **1 permissão** / **N permissões** | Plural. | B |
| 10.8 | `../index.html:2` | `lang="en"` | **lang="pt-BR"** | O navegador pode oferecer tradução e o leitor de tela pode ler com pronúncia inglesa. | A |
| 10.9 | `../index.html:9` | `<title>Bokka</title>` | **Bokka · Gestão odontológica**; idealmente por tela ("Agenda · Bokka") | Nenhuma tela muda o título da aba. | C |
| 10.10 | Cerca de 30 textos, por exemplo `pages/Perfil.tsx:293`, `pages/Usuarios.tsx:574` e `components/NotificationsPanel.tsx:356` | Travessão longo no meio da frase | Ponto, vírgula ou dois-pontos | Consistência; o restante usa "·" ou ponto. Não mexer no "—" que indica valor vazio. | C |
| 10.11 | `pages/estoque/EstoqueForm.tsx:30`, `:31`; `pages/pacientes/PacienteDocumentos.tsx:30`; `lib/procedimentoLabels.ts:4` | `Material Restaurador`, `Foto Intraoral`, `Restauração em Resina`, e os demais itens dessas listas | Só a inicial maiúscula: **Material restaurador** | Consistência com títulos e botões. | C |

**Lista de 10.2:** `components/PacienteCombobox.tsx:137` · `components/ui/Avatar.tsx:112` · `pages/agenda/AgendaPage.tsx:108`, `:184` · `pages/convenios/ConveniosPage.tsx:652`, `:667`, `:677` · `pages/dentistas/DentistasPage.tsx:113`, `:126`, `:142` · `pages/estoque/EstoquePage.tsx:112` · `pages/financeiro/AuditoriaPage.tsx:329`, `:348`, `:366` · `pages/funcionarios/FuncionariosPage.tsx:119`, `:132`, `:143` · `pages/odontograma/OdontogramaPacientePage.tsx:207` · `pages/pacientes/PacienteAnamneses.tsx:59`, `:396` · `pages/pacientes/PacienteDocumentos.tsx:99`, `:269` · `pages/pacientes/PacienteProcedimentos.tsx:159` · `pages/pacientes/PacientesPage.tsx:89`, `:122`, `:129`, `:165` · `pages/Perfil.tsx:77`, `:121` · `pages/Usuarios.tsx:178`, `:188`

## 11. Telas públicas (login, cadastro, legais)

| # | Onde | Texto atual | Recomendação | Justificativa | Prior. |
|---|---|---|---|---|---|
| 11.1 | `pages/Registro.tsx:60` | `Você terá acesso total e poderá adicionar outros usuários depois em Configurações.` | **Você terá acesso total e poderá criar o acesso da equipe depois, em Usuários e permissões.** | Informação errada: Configurações não tem cadastro de usuários. | A |
| 11.2 | `pages/Privacidade.tsx:61` | `são enviados apenas os dados de agenda necessários` ... `Dados de prontuário, odontograma e financeiros nunca são enviados ao Google.` | **Revisão jurídica do Wilson** | `GoogleCalendarCard.tsx:153` diz que vão nome do paciente, procedimento, dentista e link do prontuário, e a própria Privacidade (`:26`) lista procedimentos como dado de saúde. Os dois textos precisam bater. Decidir junto "Google Calendar" ou "Google Agenda". | A |
| 11.3 | `pages/Registro.tsx:86` | `Identificador único usado no login. 4–40 caracteres, minúsculas e números.` | **Sua equipe usa este código para entrar no sistema. De 4 a 40 letras minúsculas e números.** | §3.3 e §4.1: jargão. | B |
| 11.4 | `pages/Registro.tsx:37` | `Conta criada! Você tem acesso total como responsável.` | **Conta criada. Boas-vindas ao Bokka!** | Tom mais humano (§2.4). | C |
| 11.5 | `pages/Registro.tsx:145` e `pages/Login.tsx:187` | `Criar minha conta`, `Cadastre-se agora` | Manter até o teste existir. Depois: **Testar grátis por 7 dias** com "Sem cartão de crédito" | §3.2 e §4.2. Não há fluxo de teste nem de cobrança no frontend; prometer agora seria falso. Alinhar ao esboço r36. | B |
| 11.6 | `pages/Registro.tsx` (tela toda) | Sem menção a Termos e Privacidade | **Ao criar a conta, você concorda com os Termos de Serviço e a Política de Privacidade.**, com links | Próprio. `Termos.tsx:11` diz que criar a conta já é aceite, mas a tela não mostra os textos. Validar com o Wilson. | A |
| 11.7 | `pages/Login.tsx:76` | `Não foi possível entrar. Verifique suas credenciais.` | **Não foi possível entrar. Confira o e-mail, a senha e o código da clínica.** | "Credenciais" é jargão. | B |
| 11.8 | `pages/Login.tsx:107` | `Gerencie a rotina da sua clínica ou consultório.` | Manter | Já usa "sua clínica" (§3.3). | Manter |
| 11.9 | `components/AuthShell.tsx:17` | `Agenda com confirmação de consultas` | Manter | Não trocar por "automática no WhatsApp": no frontend só há link manual de WhatsApp (`wa.me`). | Manter |
| 11.10 | `pages/ConfirmarEmail.tsx:23` | `Acessar meu painel` | **Ir para o Início** se conectado, **Entrar** se não | Sem sessão, o botão leva ao login. | C |
| 11.11 | `pages/ConfirmarEmail.tsx:80` | `use o aviso no topo do painel` | **use o aviso no topo da tela** | A tela se chama "Início". | C |

## 12. Itens da matriz da pesquisa (§5) que não existem no frontend real

Busquei por "login(s)", "robô", "DRE", "Master", "plano", "7 dias", "teste grátis", "trial", "carnê" e "nos dois sentidos".

| Item da §5 | Situação no código |
|---|---|
| "Até 2 logins" / "Até 5 logins" | Não existe. "Login" só aparece como a tela de entrada ("Voltar para o login"), uso aceitável, e em 11.3. |
| "Robô oficial de WhatsApp" | Não existe. |
| "DRE e comissões" | Não existe. |
| "Cobrança (Asaas)" | Não existe com esse texto. O parente é o cartão Asaas em Configurações (6.1). |
| "Sincroniza nos dois sentidos" | Não existe (nota após 6.18). |
| "O que acontece depois dos 7 dias?" e "Começar 7 dias grátis" | Não existem em `Registro.tsx`; são do esboço r36. |
| Cards de planos (Start, Pro, Master) | Não há tela de planos. "Plano" só aparece nos Termos. |

Também **não** recomendo levar ao sistema, por ora, "Exporte tudo a qualquer momento" (§4.2): hoje só produtividade e fluxo de caixa têm exportação.

## 13. O que já está bom

- Estados vazios de Pacientes, Dentistas, Funcionários, Convênios, Estoque e Financeiro já trazem explicação e, na maioria, botão.
- "Novo paciente", "Novo agendamento" e "Salvar alterações" seguem §2.4.
- Faces do dente, anamnese e recuperação de senha estão claras e no vocabulário certo.
- Os textos do Google explicam bem as consequências; só precisam de 6.11 a 6.18.

## 14. Decisões para o Wilson

1. **Grupo do menu (1.3):** juntar Financeiro ao grupo "Gestão" (recomendado) ou manter grupo próprio com outro nome.
2. **Rota (seção 2):** manter `/financeiro/auditoria` (recomendado agora, menos risco) ou mudar para `/financeiro`.
3. **Configurações (6.1 e 6.5 a 6.7):** ocultar os blocos que não funcionam (recomendado) ou só reescrever.
4. **Toast (4.1):** "Consulta agendada." (recomendado) em vez de "Agendamento confirmado.".
5. **Privacidade (11.2) e Google Agenda (6.11):** revisão jurídica do texto e do nome usado.
6. **Cadastro (11.6):** redação do aceite dos Termos.

## 15. Ordem sugerida de implementação

1. **Só troca de texto, prioridade A:** itens A das seções 2 a 5, mais 1.1 a 1.3, 6.17, 7.1, 7.15, 7.17, 9.1 a 9.3, 9.6, 9.7, 9.15, 9.16, 9.26, 10.8 e 11.1.
2. **Exige pequena mudança de código:** 2.4, 5.1, 6.1 a 6.7, 8.21, 9.4, 9.5, 9.25, 10.1, plurais (10.4 a 10.7) e 11.6.
3. **Padronização B e C**, depois das decisões acima.

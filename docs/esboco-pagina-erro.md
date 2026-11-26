# Página de erro do sistema: pesquisa e especificação

Esboço: `docs/landing-esbocos/erro.html` (a barra escura embaixo é só para revisão: troca Erro / Fora do ar e Sem login / Logado).

## 1. O que os concorrentes fazem

Lido em 01/12/2026 nas páginas e nos arquivos que eles publicam. Não dá para provocar um erro 500 no sistema dos outros, então o que há de 500 é o que está publicado como página fixa ou dentro do código do app.

| Empresa | Tela | Texto | Botões | Código do erro |
|---|---|---|---|---|
| Codental | Erro 500 do app (`/500.html`) | "Ops! Alguma coisa deu errado. Por favor tente realizar a ação outra vez. Caso essa mensagem volte a aparecer, você pode reportar o problema ao nosso suporte." | Voltar | Não mostra |
| Simples Dental | Falha ao carregar o app | "Houve um erro no carregamento. Verifique sua conexão com a internet e tente recarregar a página." | Recarregar | Não mostra |
| Dentally (Reino Unido) | Erro 500 do app (`/500.html`) | "Looks like we're having some server issues." e a situação do sistema | Página de status e falar com o suporte | "500" enorme |
| iClinic (médico) | 404 do app | "A página que você está procurando não existe. Você pode ter digitado algo errado..." e link da central de suporte | Voltar | "404" |
| Simples Dental | 404 do site | "Não conseguimos encontrar essa página" | Voltar e ir para a página inicial | "404" |
| Clinicorp | 404 do site | "Não encontramos a página que você está buscando. Pense pelo lado bom, pelo menos você não está perdendo tempo procurando esse conteúdo em gavetas cheias de papel." | Voltar para a página inicial | "Erro 404" pequeno |
| Dental Office | 404 do site | "Desculpe, mas a página solicitada não pôde ser encontrada." | Voltar para o início | Não mostra |
| Ninsaúde (médico) | 404 do site | "Esta página não existe ou mudou de endereço." em quatro idiomas | Ir para a página inicial | "Erro 404" pequeno |

Não encontrei: tela de 500 da Clinicorp, do Dental Office e do iClinic; ControleOdonto (o app não respondeu); EasyDent (só o 404 padrão do servidor). Nas telas brasileiras da tabela não há página de status; a única que encontrei foi a da Dentally.

**O que se repete:** frase curta, sem termo técnico; um ou dois botões; o suporte aparece depois da tentativa, não antes. Nas duas telas brasileiras de erro do app (Codental e Simples Dental), o código não aparece.

**O que não copiei:**
- "Ops!" e piada. Para quem está com paciente na cadeira, brincadeira com o sistema parado soa mal (a piada da Clinicorp é em 404 de site, não em erro do app).
- "500" gigante: não diz nada para a dentista.
- Página de status e "já estamos resolvendo": o Bokka não tem nem página de status nem aviso automático, então não dá para prometer.

## 2. O que o esboço propõe

**Estado 1: erro genérico**
- Título: Algo deu errado por aqui
- Texto: O sistema encontrou um problema e não conseguiu carregar esta página. Recarregue para tentar novamente.

**Estado 2: fora do ar ou sem conexão**
- Título: O Bokka não está respondendo
- Texto: Pode ser uma instabilidade do sistema ou da sua conexão. Verifique e tente novamente em alguns minutos.
- Por que não "fora do ar": do navegador, queda do servidor e falta de internet da clínica costumam parecer a mesma coisa. O texto vale para os dois casos.

**Nos dois estados**
- Botão principal: Recarregar página (vira "Recarregando…" e não aceita segundo clique)
- Botão secundário: Voltar para o login, ou Voltar para o início quando a pessoa está logada
- Rodapé: Contato: suporte@bokka.com.br (o e-mail é link `mailto:` com o assunto "Erro no Bokka")

Versão 3: a pedido do Wilson, o rodapé ficou só com o contato, sem pedir código nem horário.

## 3. Visual

Versão 3, ajustada a pedido do Wilson.

- Fundo azul-marinho da marca na tela inteira, em degradê: o mesmo do painel da tela de login (`bokka-marca-1` #1E3A8A → `bokka-marca-2` #13265E → `bokka-marca-3` #0B1226, 160°). É igual nos temas Claro e Escuro, como o painel do login.
- Uma coluna só, centralizada: ícone em cima, nome "bokka" embaixo, título, texto, botões e contato. Tudo com o texto centralizado, em qualquer largura.
- Botão principal azul do sistema (`primary`), com texto branco. Botão secundário com contorno e texto brancos. Até 599px os dois ficam um embaixo do outro, na largura toda; a partir de 600px, lado a lado.
- Logo: ícone na versão escura (com brilho) e logotipo branco (`icone-k2-escuro.svg` e `logotipo-L2-escuro.svg`), como no painel do login. Ícones Lucide `RotateCw` e `ArrowLeft`, traço 1.75.
- Sem desenho de fundo atrás do texto.
- A logo está embutida no arquivo e a fonte carrega sem travar: a página aparece mesmo se o resto do sistema não carregar.

Classes sugeridas (Tailwind do projeto):

| Parte | Classes |
|---|---|
| Casca | `min-h-dvh flex items-center justify-center px-4 py-12 text-white bg-[linear-gradient(160deg,var(--color-bokka-marca-1)_0%,var(--color-bokka-marca-2)_45%,var(--color-bokka-marca-3)_100%)]` (o mesmo degradê do `<aside>` do `AuthShell`) |
| Bloco | `w-full max-w-[480px] text-center` |
| Logo | `BokkaMark size={64} withWordmark empilhado wordmarkAltura={33} sobreEscuro` com `items-center` e `gap-4` |
| Título | `mt-9 text-[28px] min-[600px]:text-4xl font-bold leading-tight tracking-[-0.02em] focus:outline-none` com `tabIndex={-1}` |
| Texto | `mt-3 text-base leading-[1.55]` |
| Ações | `mt-8 grid gap-3 min-[600px]:flex min-[600px]:justify-center` |
| Botão principal | `Button size="lg"` (variante `primary`, sem mudança) |
| Botão secundário | `Button size="lg"` com `bg-transparent text-white border border-white hover:bg-white/10` |
| Contato | `mt-8 pt-6 border-t border-white/30 text-sm leading-relaxed`; link `font-semibold underline underline-offset-[3px]` |
| Foco | anel `outline-2 outline-bokka-primary-ring outline-offset-[3px]` (#93B8FC) |

**Contraste medido na tela** (mínimo 4,5:1 para texto). O fundo é um degradê, então vale o ponto mais claro dele (#1E3A8A):

| Item | Contraste |
|---|---|
| Título, texto, contato e link (branco) | 10,36 no ponto mais claro; 14,32 no meio; 18,60 no mais escuro |
| Botão principal (branco sobre #2A6BF2) | 4,68 |
| Botão secundário (texto e contorno brancos) | 10,36 ou mais |
| Anel de foco (#93B8FC) | 5,18 ou mais |

Antes, o branco sobre o azul #2A6BF2 dava 4,68:1. No marinho, o pior ponto dá 10,36:1.

## 4. Para o Frontend

1. **Hoje não existe página de erro.** Não há `ErrorBoundary` no `src`: se uma tela quebrar ao desenhar, o React desmonta tudo e a pessoa vê a página em branco. Isso também acontece se um pedaço do app (as rotas são `lazy`) não carregar.
2. **Onde usar:** um `ErrorBoundary` em volta do app com esta página. Recomendo um segundo, dentro do `AppLayout`, com os mesmos textos no `EmptyState` (sem o fundo marinho): assim o menu continua na tela quando só uma página quebra.
3. **Onde não usar:** falha ao salvar ou em uma consulta isolada continua no aviso (toast) ou no bloco da tela, como hoje. Trocar a tela inteira faria a pessoa perder o que digitou.
4. **Logado não vai para o login:** o `/login` devolve quem está logado para o início (`RedirectIfAuthed`). Por isso o rótulo muda para "Voltar para o início". Use carregamento completo (`window.location.assign`), não `Link`, para limpar o estado quebrado. Sem login, mantenha o código da clínica com `comCodigo`.
5. **Tema:** a página é igual nos temas Claro e Escuro (fundo marinho fixo, como o painel do login). Não precisa ler o tema.
6. **Acessibilidade:** ao entrar a página, mover o foco para o título (como no `AuthShell`). Título da aba: "Algo deu errado · Bokka" ou "Sem resposta · Bokka".
7. **Versão fixa:** se o servidor do site também responder 500, 502, 503 ou 504, dá para usar o HTML do esboço (sem a barra de revisão e sem o script que lê a URL), porque o React não chega a carregar.

## 5. Para o Backend

1. **Quase nenhum erro chega como 500.** O `GlobalExceptionHandler.handleRuntime` transforma toda `RuntimeException` não tratada em 400 e devolve `ex.getMessage()`, que o `friendlyMessage()` mostra na tela. Assim, um erro interno pode aparecer com texto técnico e a página nunca teria um "Erro 500" para mostrar. Sugestão para avaliar: responder 500 com mensagem genérica e registrar o detalhe no log. Antes, conferir se alguma regra de negócio usa `RuntimeException` para mostrar mensagem ao usuário.

## 6. Dependências e limites

- O e-mail suporte@bokka.com.br já aparece na página de suporte e no PDF exportado. Não verifiquei se a caixa recebe mensagens.
- Não fiz página 404: o app manda qualquer endereço desconhecido para o início e o pedido era erro ou fora do ar.
- Não testado: leitor de tela real, teclado real (o anel de foco está no CSS, mas o navegador de teste não o exibe com tecla simulada), outros navegadores e a página com a fonte bloqueada.

## Fontes

- https://app.codental.com.br/500.html e https://app.codental.com.br/404.html
- https://app.simplesdental.com (texto no código público do app) e 404 de https://www.simplesdental.com
- https://app.dentally.co/500.html
- 404 de https://www.clinicorp.com, https://www.dentaloffice.com.br, https://app.iclinic.com.br e https://ninsaude.com

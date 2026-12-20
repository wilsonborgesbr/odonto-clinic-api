# Guia de textos do Bokka

Consulte este guia antes de escrever qualquer texto de tela, mensagem de erro, aviso ou e-mail do sistema.

## Tom

- Linguagem de software de gestão: impessoal ou no imperativo formal.
- Sem "você", sem conversa informal e sem exclamações.
- Sem travessão (traço longo). Use ponto, vírgula ou dois-pontos.
- Não cite o Bokka dentro das telas operacionais. Use "o sistema" quando for preciso.
- Ajuda curta: uma frase, no máximo duas quando houver regra de negócio.
- Acentuação sempre correta.
- Relação com dentistas é de parceria: nunca "salário", "ponto", "folha" ou "plantão".
- Confirmações destrutivas: título sem interrogação ("Excluir agendamento") e mensagem começando por "Confirma ...?".

## Glossário (15 termos fixos)

1. **Comissões de dentistas**: título do módulo. Categoria financeira: "Comissões e diárias de dentistas".
2. **Modelo de comissão**: Sem comissão, Percentual, Valor fixo, Diária, Diária mais percentual ou valor fixo. Não usar "modelo de repasse" nem "Diária + percentual".
3. **Percentual padrão / Regra de comissão**: percentual do dentista quando não há regra; regra por especialidade ou por procedimento, em percentual ou valor fixo.
4. **Base de cálculo**: Recebido líquido, Recebido bruto, Produzido.
5. **Diária de atendimento**: valor por dia de atendimento do dentista parceiro; tipos "Diária inteira" e "Meia diária".
6. **Lançamento manual / Sugestão da agenda**: substitui "lançada à mão"; sugestão é o dia com atendimento realizado e sem diária.
7. **Período de apuração / Fechamento / Ajuste**: período calculado; congelamento de itens, diárias e ajustes; diferença gerada após o fechamento.
8. **Pagamento (das comissões)**: nas telas de fechamento continua "Registrar pagamento", "Data do pagamento" e os selos "Pago" e "Paga". O termo "repasse" não foi aprovado.
9. **Situação**: substitui "Status" na tela. Diária: Pendente, Fechada, Paga. Fechamento: Fechado, Pago, Cancelado.
10. **Proprietário ou sócio**: perfil que altera comissões e valores fora do padrão. Em avisos gerais de acesso: "Solicite ao proprietário ou administrador".
11. **Posterior à data atual**: substitui "depois de hoje" nas validações de data, na tela e no servidor.
12. **Selecione / Informe / Registrar**: substituem "Escolha", "marcar", "guardar", "olhar" e "começar registrando".
13. **Tente novamente / Reconectar**: nunca "tente de novo", "confira de novo", "consultar de novo" ou "conecte de novo".
14. **Não foi possível... / Nenhum ...**: substituem "não deu para", "algo deu errado por aqui", "tudo certo por aqui" e "nada por enquanto".
15. **Google Agenda / Central de notificações / o Bokka**: nomes fixos em português; nunca "Google Calendar", "sino da barra superior", "da Bokka" ou "na Bokka".

## Padrões de frase

- Erro de ação: "Não foi possível {ação}. Tente novamente."
- Lista vazia: "Nenhum {item} registrado." ou "Nenhum {item} no período."
- Exemplo em campo: "Ex.: 36" (com ponto).
- Valor monetário de comissão por procedimento: "R$ 150,00 (valor fixo)".
- Data futura recusada: "A data {do campo} não pode ser posterior à data atual."

## Onde está a referência completa

A revisão aprovada pelo Wilson, item a item, fica no HTML de revisão de textos gerado pelo Maestro. Mensagens do servidor seguem as mesmas regras e são de responsabilidade do Backend.

# Agente de correção próprio do Recognitor — design

Data: 22/12/2026. Decisões do dono tomadas nesta data, salvo indicação.

## Intenção

O `recognitor corrigir` entrega hoje o relatório a um CLI de terceiros (Codex, Claude Code, agy), que carrega o
que quiser: apps da conta, conectores, skills, subagentes. Isso custa tokens (o Codex mandava ~200 mil tokens de
ferramentas por pedido e derrubava a IA local) e tira do Recognitor o controle do que o agente pode fazer.

O dono quer um **agente único de correção, do próprio Recognitor**, usado **só para as correções que o Recognitor
pede**. Qualquer modelo que corrigir (IA local, GPT, Gemini, Claude) passa por ele, com as mesmas ferramentas e as
mesmas travas. Assim o Recognitor deixa de só apontar e passa a garantir a qualidade do que é corrigido.

## Objetivos

- Um agente pequeno, dentro do Recognitor, com 4 ferramentas e instruções curtas: prompt fixo de 2 a 3 mil tokens.
- Um só protocolo para todos os modelos: o chat da OpenAI com ferramentas (`/v1/chat/completions`), que o InferSSD,
  a OpenAI, o Gemini e a Anthropic aceitam. Muda só endereço, chave e modelo.
- Travas que valem para qualquer modelo, conferidas pelo Recognitor e não pela boa vontade do agente.
- Registro de cada chamada (tokens, ferramentas usadas, resultado) no log do lote.

## Fora do escopo

- Uso geral: o agente não é um assistente e não roda fora do `corrigir`.
- Shell livre, web, imagens, memória, subagentes, MCP.

## Anti-objetivos

- Uma chave de API escrita em arquivo do projeto, em log ou na saída.
- O agente "consertar" calando o utilitário (supressão) ou mudando contratos.
- Trocar a revisão por utilitários pela opinião de um modelo: quem julga continua sendo a revisão.

## Acesso aos modelos: misto (decisão do dono)

| `--agente` | Quem corrige | Como |
|---|---|---|
| `local` (padrão) | agente próprio | InferSSD (`IaLocal`, como hoje) |
| `openai` | agente próprio | API da OpenAI, chave em `RECOGNITOR_OPENAI_KEY` |
| `gemini` | agente próprio | endpoint OpenAI-compatível do Gemini, chave em `RECOGNITOR_GEMINI_KEY` |
| `anthropic` | agente próprio | endpoint OpenAI-compatível da Anthropic, chave em `RECOGNITOR_ANTHROPIC_KEY` |
| `codex`, `claude`, `agy` | CLI (plano B) | como hoje, restritos às ferramentas de editar (PR #8) |

- A assinatura do ChatGPT e a do Claude só valem nos CLIs oficiais; o agente próprio usa chave de API, cobrada à
  parte, por token. Sem chave, a opção aparece como indisponível no painel e a CLI diz qual variável falta.
- Chaves: só por variável de ambiente ou pelo arquivo `~/.config/recognitor/chaves` (um `NOME=valor` por linha,
  permissão 600, recusado se for legível por outros). Quem preenche é o dono. Nunca vão para log, histórico,
  relatório nem saída.
- Modelo e endereço de cada provedor: padrões no código, sobrescritos por `RECOGNITOR_<PROVEDOR>_URL` e
  `RECOGNITOR_<PROVEDOR>_MODELO`. Os padrões exatos dos modelos ficam para o construtor confirmar na hora (nomes
  mudam); o local continua perguntando ao `/v1/models`.

## O agente

Um laço simples por lote: manda a tarefa, recebe chamadas de ferramenta, executa, devolve o resultado, até
`terminar`, o limite de passos, o limite de tokens ou o prazo (60 min, como hoje).

**Instruções fixas** (curtas, em português): o que é o Recognitor, as regras que já estão na tarefa de hoje (sem
commit, sem mexer no `recognitor.yml` e em `.recognitor/`, sem supressão, sem mudar contratos, mudar só o
necessário, manter os testes passando) e como usar as ferramentas. A tarefa é a mesma de `Correcao.tarefa`.

**Ferramentas:**

| Ferramenta | Parâmetros | Faz | Travas |
|---|---|---|---|
| `ler` | `arquivo`, `de`, `ate` | devolve as linhas pedidas, numeradas | só arquivos rastreados pelo git; nunca `.env*`, chaves, nem o que o `ignorar` exclui; até 400 linhas por chamada |
| `trocar` | `arquivo`, `antigo`, `novo` | troca um trecho que aparece exatamente uma vez | só arquivos do lote; recusa se `novo` trouxer supressão que `antigo` não tinha; recusa os protegidos |
| `testar` | — | roda o comando `testes` do `recognitor.yml` do projeto e devolve o fim da saída | só existe se o projeto definir `testes`; o comando é do dono, o agente não escolhe |
| `propor_arquivo` | `caminho`, `conteudo`, `motivo` | guarda a proposta de um arquivo novo; não cria nada | caminho dentro do projeto, fora dos protegidos, do `ignorar` e de `.env*`; sem supressão; até 200 KB |
| `terminar` | `resumo`, `nao_corrigidos` | encerra o lote | — |

Erro de ferramenta (trecho não achado, arquivo fora do lote, supressão) volta ao modelo como resultado, para ele
tentar de novo; não derruba o lote.

## Arquivos novos: pedido para o dono aprovar (decisão do dono, 22/12/2026)

Hoje um CLI cria arquivo e o Recognitor o prepara para o commit sem avisar. Passa a ser assim:

- O agente próprio não cria arquivo: usa `propor_arquivo`. A proposta fica em `propostas/N.json` na pasta do
  relatório (caminho, conteúdo, motivo, agente, lote, achados do lote).
- Arquivo criado por um CLI não é mais preparado: sai da árvore de trabalho e vira uma proposta igual.
- A saída do `corrigir` e o painel avisam: "N arquivos novos esperando a sua aprovação".
- `recognitor propostas <caminho>` lista as pendentes; `--aprovar N` cria o arquivo e o prepara; `--recusar N`
  descarta. O painel tem os mesmos botões. A decisão vai para o histórico.
- Um arquivo aprovado entra na próxima revisão como qualquer mudança.

**Limites por lote:** 80 passos e um teto de tokens somados (padrão 400 mil, ajustável por
`RECOGNITOR_CORRETOR_TOKENS`). Estourou: o lote termina como "falhou", e o que já foi trocado passa pela conferência
abaixo como qualquer outro resultado.

**Comentários de supressão reconhecidos:** `nosemgrep`, `NOPMD`, `CHECKSTYLE:OFF`, `CHECKSTYLE.OFF`,
`@SuppressWarnings`, `@SuppressFBWarnings`, `eslint-disable`, `# noqa`, `trivy:ignore`, `bearer:disable`.

## Travas depois do lote (para todos os agentes, CLIs inclusive)

Hoje `rodarLote` já recusa commit e mudança nos protegidos. Passa a conferir também, no diff do lote:

1. **Só os arquivos do lote mudaram.** Mudou outro: esses arquivos voltam ao estado de antes do lote e o histórico
   registra quais eram (é o caso do `Audio.java` e do exemplo `.yml` de 22/12).
2. **Nenhuma supressão nova.** Linha adicionada com um dos marcadores acima: o lote é recusado e desfeito.
3. **A revisão não piorou.** Depois do lote, uma revisão nova. Se houver achado que reprova e não existia antes nos
   arquivos do lote, o lote é desfeito (os arquivos voltam ao que eram antes dele) e conta como "falhou".

"Desfazer" usa o conteúdo dos arquivos guardado antes do lote, não `git checkout`, porque lotes anteriores já
deixaram mudanças preparadas.

No `corrigir` sem `--incluir-antigos` (um lote só), a revisão da trava 3 é a mesma que o dono rodaria depois.

## Registro

- `correcao-<agente>-lote-N.log`: uma linha JSON por passo (modelo, tokens de entrada e saída, ferramenta,
  parâmetros resumidos, resultado resumido). Sem chave, sem conteúdo inteiro de arquivo.
- Histórico (`historico.jsonl`): o registro de hoje ganha `tokens_entrada`, `tokens_saida`, `passos` e, quando for o
  caso, `desfeito` com o motivo.

## Onde muda no código

- Pacote novo `dev.recognitor.corretor`: o laço, as ferramentas, o cliente HTTP do chat (Jackson + `HttpClient`, sem
  dependência nova), os provedores e as chaves.
- `Agente`: ganha `OPENAI`, `GEMINI`, `ANTHROPIC`; `LOCAL` passa a usar o agente próprio. `CODEX`, `CLAUDE`, `AGY`
  seguem como CLIs.
- `Correcao.rodarLote`: chama o agente próprio ou o CLI, e aplica as travas novas 1 a 3 para os dois.
- `Config`: chave nova `testes` (texto, comando do projeto).
- Painel e `ServidorPainel.AGENTES`: as opções novas, com "indisponível" quando falta a chave.
- `Recognitor.java`, README e `skill/SKILL.md`: a ajuda e os nomes novos.

## Abordagens consideradas

- **Hermes enxuto:** aberto e ajustável, mas é um assistente geral (instruções, memória, skills); o prompt fixo dele
  passa de 60 KB como vem. Descartado: o Recognitor não controlaria as ferramentas.
- **Codex restrito:** já funciona com ~8 mil tokens (PR #8), mas não é nosso para ajustar. Fica como plano B.
- **Agente próprio (escolhido pelo dono):** menor prompt, controle total, mesmas travas para qualquer modelo; custa
  código novo para manter.

## Deixado para quem constrói

- Os nomes exatos dos modelos padrão de cada provedor e os endereços OpenAI-compatíveis atuais.
- O formato exato das instruções fixas, desde que curtas e com as regras acima.
- Como resumir parâmetros e resultados no log.
- Confirmar que o InferSSD aceita `/v1/chat/completions` com ferramentas; se não, usar `/v1/responses` só para ele.

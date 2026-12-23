# Agente de correção próprio — plano de implementação

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** o `recognitor corrigir` passa a ter um agente próprio (IA local, OpenAI, Gemini, Anthropic) com 5 ferramentas e travas do Recognitor, e as mesmas travas passam a valer para os CLIs.

**Architecture:** pacote novo `dev.recognitor.corretor` com um laço de chat (formato OpenAI `/v1/chat/completions` com ferramentas), as ferramentas e as propostas de arquivo novo. `Correcao.rodarLote` escolhe entre o agente próprio e o CLI e, depois de qualquer um, aplica as travas: fora do lote volta, supressão desfaz, revisão pior desfaz, arquivo criado vira proposta.

**Tech Stack:** Java 25, Maven, Jackson, `java.net.http.HttpClient`, JUnit 5. Sem dependência nova.

**Spec:** `docs/superpowers/specs/2026-12-22-agente-de-correcao-design.md`

## Global Constraints

- Nenhuma dependência nova no `pom.xml`.
- Nomes em português; Checkstyle do Recognitor (linha ≤ 120, sem maiúsculas seguidas em nomes: `AbbreviationAsWordInName`).
- Chave de API nunca em log, histórico, relatório, saída nem mensagem de erro.
- Chaves: `RECOGNITOR_OPENAI_KEY`, `RECOGNITOR_GEMINI_KEY`, `RECOGNITOR_ANTHROPIC_KEY`, ou o arquivo `~/.config/recognitor/chaves` (`NOME=valor`, recusado se legível por grupo ou outros).
- Endereço/modelo: `RECOGNITOR_<PROVEDOR>_URL`, `RECOGNITOR_<PROVEDOR>_MODELO` (PROVEDOR = OPENAI, GEMINI, ANTHROPIC); local continua com `IaLocal`.
- Limites por lote: 80 passos; 400 mil tokens somados (`RECOGNITOR_CORRETOR_TOKENS`); `ler` até 400 linhas; `propor_arquivo` até 200 KB; prazo 60 min (`Correcao.PRAZO`).
- Marcadores de supressão: `nosemgrep`, `NOPMD`, `CHECKSTYLE:OFF`, `CHECKSTYLE.OFF`, `@SuppressWarnings`, `@SuppressFBWarnings`, `eslint-disable`, `# noqa`, `trivy:ignore`, `bearer:disable`.
- Protegidos: `recognitor.yml`, `.recognitor/` (como `Correcao.PROTEGIDOS`).
- Nenhum commit sem o Recognitor: cada commit deste plano é `recognitor . && recognitor publicar . --mensagem "..."` (não `git commit`).
- A branch `feat/agente-de-correcao` está sobre o PR #8 (`fix/ia-local-sem-apps`); depois que o #8 for mesclado, o PR desta vai contra `main`.

## Review Focus

1. Caminho com `..`, absoluto ou link simbólico para fora do projeto em `ler`, `trocar`, `propor_arquivo` → erro devolvido ao modelo, nada lido ou escrito fora (testes na Task 5).
2. `trocar` com `antigo` vazio, ausente ou repetido → erro com a contagem, arquivo intacto; fim de linha CRLF preservado (Task 5).
3. Modelo que responde só texto, JSON de argumentos inválido ou ferramenta desconhecida → vira mensagem de erro e o laço segue; 3 respostas seguidas sem ferramenta encerram como "falhou" (Task 6).
4. Provedor sem chave → mensagem que nomeia a variável, sem chamar a rede, e o painel marca indisponível (Tasks 2 e 9).
5. Arquivo não UTF-8 ou binário em `ler` → erro "não é texto UTF-8", sem exceção (Task 5).

---

### Task 1: `testes` no recognitor.yml

**Files:** Modify `src/main/java/dev/recognitor/nucleo/Config.java`; Test `src/test/java/dev/recognitor/nucleo/ConfigTest.java`

**Interfaces:** Produces `Optional<String> Config.testes()`.

- [ ] **Step 1: testes que falham** — `testesVemDoYml`: yml `testes: "mvn -q test"` → `Optional.of("mvn -q test")`; `semTestesEhVazio`: sem chave → `Optional.empty()`; `testesVazioEhInvalido`: `testes: ""` → `IllegalArgumentException` com "testes".
- [ ] **Step 2:** `mvn -q test -Dtest=ConfigTest` → FAIL (método não existe).
- [ ] **Step 3:** campo `testes` e `case "testes"` em `aplicar` (texto não vazio).
- [ ] **Step 4:** `mvn -q test -Dtest=ConfigTest` → PASS.
- [ ] **Step 5:** commit `feat(config): comando de testes do projeto (testes)`.

### Task 2: provedores e chaves

**Files:** Create `src/main/java/dev/recognitor/corretor/Provedor.java`, `Chaves.java`; Test `src/test/java/dev/recognitor/corretor/ProvedorTest.java`

**Interfaces:**
- Produces `record Provedor(String id, String url, String modelo, String chave)` com `toString()` que **omite a chave**.
- Produces `static Chaves Chaves.ler(Map<String,String> ambiente, Path arquivo)`; `Optional<String> Chaves.de(String variavel)` (ambiente vence o arquivo); lança `IllegalStateException("~/.config/recognitor/chaves pode ser lido por outros: chmod 600")` se o arquivo tiver permissão de grupo/outros.
- Produces `static Provedor Provedor.de(String id, Chaves chaves, Map<String,String> ambiente, IaLocal ia)` para `local|openai|gemini|anthropic`; sem chave lança `IllegalStateException` cuja mensagem contém o nome da variável (`RECOGNITOR_OPENAI_KEY` etc.) e não contém valor algum.
- Produces `static boolean Provedor.disponivel(String id, Chaves chaves)` (local: sempre true).
- Padrões de URL: openai `https://api.openai.com/v1`, gemini `https://generativelanguage.googleapis.com/v1beta/openai`, anthropic `https://api.anthropic.com/v1`; modelos padrão: confirmar o atual de cada provedor na hora e registrar no Javadoc (sobrescrevíveis por `_MODELO`). Local: `ia.url()`, `ia.modelo()`, chave vazia.

- [ ] **Step 1: testes que falham** — `ambienteVenceArquivo`; `arquivoLegivelPorOutrosEhRecusado` (arquivo 644); `semChaveNomeiaAVariavel` (mensagem contém `RECOGNITOR_GEMINI_KEY`); `toStringNaoMostraChave` (chave `"sk-segredo"` não aparece em `toString()`); `urlEModeloSobrescritos` (`RECOGNITOR_OPENAI_URL`/`_MODELO`); `localNaoPrecisaDeChave`.
- [ ] **Step 2:** rodar → FAIL. **Step 3:** implementar. **Step 4:** `mvn -q test -Dtest=ProvedorTest` → PASS.
- [ ] **Step 5:** commit `feat(corretor): provedores e chaves de API`.

### Task 3: cliente do chat

**Files:** Create `src/main/java/dev/recognitor/corretor/Modelo.java`, `ClienteChat.java`; Test `src/test/java/dev/recognitor/corretor/ClienteChatTest.java`

**Interfaces:**
- Produces `interface Modelo { Resposta responder(ArrayNode mensagens, ArrayNode ferramentas) throws IOException; }`
- Produces `record Resposta(ObjectNode mensagem, List<Chamada> chamadas, long tokensEntrada, long tokensSaida)`; `record Chamada(String id, String nome, String argumentos)` (aninhados em `Modelo`).
- Produces `ClienteChat(Provedor p, HttpClient http) implements Modelo`: POST `{url}/chat/completions` com `model`, `messages`, `tools`, `tool_choice:"auto"`; cabeçalho `Authorization: Bearer <chave>` só se a chave não for vazia; prazo 10 min por chamada; status ≠ 200 → `IOException("<provedor> respondeu <status>: <até 300 chars do corpo>")` sem a chave.

- [ ] **Step 1: testes que falham** com `com.sun.net.httpserver.HttpServer` local: `mandaModeloMensagensEFerramentas` (confere o corpo recebido), `leChamadasETokens` (resposta com `tool_calls` e `usage.prompt_tokens`/`completion_tokens`), `semChaveNaoMandaAuthorization`, `erroNaoMostraChave`.
- [ ] **Step 2:** FAIL. **Step 3:** implementar. **Step 4:** PASS.
- [ ] **Step 5: conferir o InferSSD** — com o serviço no ar, `curl -s http://172.17.0.1:8792/v1/chat/completions` com uma ferramenta `eco(texto)` e "chame eco com ok". Esperado: `choices[0].message.tool_calls[0].function.name == "eco"`. Se não vier `tool_calls`, registrar a decisão no ledger e fazer `ClienteChat` usar `/v1/responses` só para o local.
- [ ] **Step 6:** commit `feat(corretor): cliente do chat no formato OpenAI`.

### Task 4: propostas de arquivo novo

**Files:** Create `src/main/java/dev/recognitor/corretor/Propostas.java`; Modify `src/main/java/dev/recognitor/Recognitor.java`; Test `src/test/java/dev/recognitor/corretor/PropostasTest.java`

**Interfaces:**
- Produces `record Proposta(int numero, String caminho, String conteudo, String motivo, String agente, int lote, String estado)` (`estado`: `pendente|aprovada|recusada`).
- Produces `Propostas(Path pastaRelatorio)`; `int salvar(String caminho, String conteudo, String motivo, String agente, int lote)` → grava `propostas/N.json`; `List<Proposta> pendentes()`; `void aprovar(int n, Path projeto, Executor ex)` (cria o arquivo, `git add -- caminho`, estado `aprovada`; recusa se o arquivo já existir); `void recusar(int n)`.
- CLI: `recognitor propostas <caminho> [--aprovar N | --recusar N]` usando o último relatório (`Correcao.ultimoRelatorio`); a decisão vai ao histórico (`tipo:"proposta"`, `numero`, `caminho`, `decisao`).

- [ ] **Step 1: testes que falham** — `salvarNumeraEmOrdem`; `aprovarCriaEPrepara` (repositório git temporário; `git diff --cached --name-only` contém o caminho); `aprovarRecusaSeJaExiste`; `recusarNaoCria`; `pendentesSoListaAsPendentes`.
- [ ] **Step 2:** FAIL. **Step 3:** implementar + subcomando. **Step 4:** PASS.
- [ ] **Step 5:** commit `feat(corretor): arquivos novos viram propostas para o dono aprovar`.

### Task 5: ferramentas

**Files:** Create `src/main/java/dev/recognitor/corretor/Supressoes.java`, `Ferramentas.java`; Test `src/test/java/dev/recognitor/corretor/FerramentasTest.java`

**Interfaces:**
- Produces `static boolean Supressoes.contem(String texto)` e `static List<String> Supressoes.novas(String antes, String depois)` (marcadores presentes em `depois` e ausentes em `antes`).
- Produces `Ferramentas(Path projeto, Set<String> doLote, Config config, Executor ex, Propostas propostas, String agente, int lote)`; `ArrayNode Ferramentas.definicoes()` (5 ferramentas; `testar` só se `config.testes()` existir); `String Ferramentas.executar(String nome, String argumentosJson)` — devolve texto ao modelo; erro vira texto começando por `ERRO:`; `boolean Ferramentas.terminou()`; `String Ferramentas.resumo()`.
- `ler`: só arquivo rastreado (`git ls-files`), dentro do projeto depois de `toRealPath`, fora de `.env*` e do `config.ignorar()`; linhas numeradas `N: texto`; máximo 400.
- `trocar`: só `doLote`; `antigo` não vazio e com exatamente 1 ocorrência; recusa se `Supressoes.novas(antigo, novo)` não for vazio; recusa protegidos; preserva o resto do arquivo byte a byte.
- `testar`: `sh -c <config.testes()>` via `Executor`, prazo 20 min, devolve código e as últimas 80 linhas.
- `propor_arquivo`: valida caminho (dentro do projeto, não existe, não protegido, fora do `ignorar` e de `.env*`), sem supressão, ≤ 200 KB; chama `propostas.salvar(...)` (Task 4) e devolve "proposta N guardada para o dono aprovar".
- `terminar`: guarda `resumo` e `nao_corrigidos`.

- [ ] **Step 1: testes que falham** — `lerDevolveLinhasNumeradas`; `lerRecusaForaDoProjeto` (`../x`, `/etc/passwd`, link simbólico para fora); `lerRecusaEnv`; `lerRecusaBinario` (bytes inválidos → `ERRO:` "não é texto UTF-8"); `trocarSoNoLote`; `trocarRecusaRepetidoOuAusente` (mensagem com a contagem; arquivo intacto); `trocarPreservaCrlf`; `trocarRecusaSupressaoNova` (`// NOPMD` em `novo`); `trocarAceitaSupressaoQueJaExistia`; `trocarRecusaProtegido`; `semTestesNaoOfereceTestar`; `testarRodaOComandoDoDono`; `ferramentaDesconhecidaViraErro`; `argumentosInvalidosViramErro`.
- [ ] **Step 2:** FAIL. **Step 3:** implementar.
- [ ] **Step 4:** `mvn -q test -Dtest='FerramentasTest'` → PASS.
- [ ] **Step 5:** commit `feat(corretor): as ferramentas do agente e as travas delas`.

### Task 6: o laço do agente

**Files:** Create `src/main/java/dev/recognitor/corretor/Corretor.java`; Test `src/test/java/dev/recognitor/corretor/CorretorTest.java`

**Interfaces:**
- Consumes `Modelo`, `Ferramentas`.
- Produces `record Corretor.Resultado(boolean terminou, int passos, long tokensEntrada, long tokensSaida, String motivo, String resumo)`.
- Produces `Corretor(int maxPassos, long maxTokens)`; `Corretor.padrao()` (80, `RECOGNITOR_CORRETOR_TOKENS` ou 400000); `Resultado corrigir(String tarefa, Modelo m, Ferramentas f, Path log) throws IOException`.
- Instruções fixas: constante `INSTRUCOES` (≤ 1.500 caracteres), com as regras do spec e "use propor_arquivo para arquivo novo; termine com terminar".
- Log: uma linha JSON por passo `{passo, tokens_entrada, tokens_saida, ferramenta, argumentos (≤200 chars), resultado (≤300 chars)}`.

- [ ] **Step 1: testes que falham** com um `Modelo` falso roteirizado: `terminaQuandoOModeloChamaTerminar` (ler → trocar → terminar; `terminou=true`, passos=3, tokens somados); `paraNoLimiteDePassos` (`motivo` contém "passos"); `paraNoLimiteDeTokens`; `tresRespostasSemFerramentaEncerram`; `resultadoDaFerramentaVoltaAoModelo` (mensagem `role=tool` com `tool_call_id`); `logNaoTemOConteudoInteiro` (resultado de `ler` de 400 linhas aparece cortado).
- [ ] **Step 2:** FAIL. **Step 3:** implementar. **Step 4:** PASS.
- [ ] **Step 5:** commit `feat(corretor): o laço do agente de correção`.

### Task 7: o agente próprio e as travas no `rodarLote`

**Files:** Modify `src/main/java/dev/recognitor/correcao/Agente.java`, `Correcao.java`; Test `src/test/java/dev/recognitor/correcao/CorrecaoTest.java`

**Interfaces:**
- `Agente`: `LOCAL, OPENAI, GEMINI, ANTHROPIC` (próprios, `boolean proprio()` true) e `CLAUDE, CODEX, AGY` (CLIs). `comando(...)` só para CLIs.
- `Correcao` ganha construtor `Correcao(Executor ex, Path dados, IaLocal ia, Function<Agente, Modelo> modelos)`; o antigo delega com a fábrica padrão (`ClienteChat` com `Provedor.de`).
- `rodarLote`: para agente próprio, monta `Ferramentas` com os arquivos do lote e roda `Corretor`; para CLI, como hoje. Depois, para os dois:
  1. arquivos mudados fora do lote voltam ao conteúdo de antes do lote (guardado num `Map<String, byte[]>` antes); registrar `fora_do_lote` no histórico;
  2. `Supressoes.novas` sobre cada arquivo mudado → desfaz o lote todo, resultado `recusada`, código 1;
  3. arquivos criados (não rastreados novos) → viram propostas e saem da árvore;
  4. histórico ganha `tokens_entrada`, `tokens_saida`, `passos` (próprio) e `propostas`.
- `tarefa(...)` para lote: os "arquivos do lote" são os `arquivo` dos achados (`Lotes.Lote.arquivos()` ou os de `achadosParaCorrigir`).

- [ ] **Step 1: testes que falham** — `agenteProprioCorrigeComModeloFalso` (modelo falso faz `trocar` em A.java e `terminar`; código 0, mudança preparada, histórico com tokens); `cliForaDoLoteVolta` (AgenteFalso muda A.java e B.java; B.java volta, A.java fica); `supressaoNovaDesfazOLote` (AgenteFalso põe `// NOPMD`; código 1, A.java igual ao commit); `arquivoCriadoPorCliViraProposta` (C.java some da árvore e aparece em `pendentes()`); `separaAgentesPropriosDosCli` (`LOCAL.proprio()` true, `CODEX.proprio()` false).
- [ ] **Step 2:** FAIL. **Step 3:** implementar. **Step 4:** `mvn -q test` → PASS (suíte inteira; os testes antigos do CLI continuam).
- [ ] **Step 5:** commit `feat(corrigir): agente próprio e travas para todos os agentes`.

### Task 8: a revisão não pode piorar

**Files:** Modify `src/main/java/dev/recognitor/correcao/Correcao.java`, `src/main/java/dev/recognitor/Recognitor.java`, `src/main/java/dev/recognitor/painel/RotinasPadrao.java`; Test `CorrecaoTest.java`

**Interfaces:**
- `executar(Path projeto, Agente agente, Path pastaRelatorio, String origem, Revisor revisor)` (o revisor entra também no caminho de um lote só); chamadas em `Recognitor.corrigir` e `RotinasPadrao.corrigir` passam `Correcao.revisorPadrao(...)`.
- Depois de um lote com código 0: `revisor.revisar(p)`; compara os achados que reprovam (`reprova(a)`) nos arquivos do lote, por `(arquivo, regra)`, entre o relatório de antes e o novo; se houver par novo → restaura os arquivos do lote, `git add -u`, resultado `desfeito` com a lista, código 3.
- Em `executarComAntigos`, o relatório "de antes" de cada lote é o da última revisão (a do lote anterior); a revisão final continua.

- [ ] **Step 1: testes que falham** — `revisaoPiorDesfazOLote` (Revisor falso devolve relatório com novo achado que reprova em A.java; A.java volta; histórico `desfeito`); `revisaoIgualMantem`; `achadoNovoForaDoLoteNaoDesfaz`.
- [ ] **Step 2:** FAIL. **Step 3:** implementar. **Step 4:** `mvn -q test` → PASS.
- [ ] **Step 5:** commit `feat(corrigir): lote que piora a revisão é desfeito`.

### Task 9: CLI, painel e documentação

**Files:** Modify `Recognitor.java`, `painel/ServidorPainel.java`, `painel/RotinasPadrao.java`, `painel/Rotinas.java`, `src/main/resources/painel/painel.html`, `README.md`, `skill/SKILL.md`; Test `src/test/java/dev/recognitor/painel/PainelTest.java`

**Interfaces:**
- `ServidorPainel.AGENTES` = `local, openai, gemini, anthropic, claude, codex, agy`.
- `Rotinas.agentes()` lista os disponíveis (próprios com `Provedor.disponivel`, CLIs com `Agente.instalados`).
- `Rotinas`: `List<JsonNode> propostas()`, `String decidirProposta(int n, boolean aprovar)`; rotas `GET /propostas`, `POST /proposta` (`{numero, aprovar}`), com o mesmo token do painel.
- Painel: rádios novos (desabilitados com "sem chave" quando indisponíveis), caixa "Arquivos novos esperando a sua aprovação" com aprovar/recusar.
- Ajuda da CLI e README: `--agente local|openai|gemini|anthropic|claude|codex|agy`, `propostas`, `testes`, chaves.

- [ ] **Step 1: testes que falham** — `painelAceitaOsAgentesNovos`; `painelListaPropostas`; `painelAprovaProposta`; `painelRecusaAgenteDesconhecido` (continua).
- [ ] **Step 2:** FAIL. **Step 3:** implementar + docs. **Step 4:** `mvn -q test` → PASS.
- [ ] **Step 5:** `mvn -q verify -Pdocker -DskipTests` (imagem nova), `recognitor .` → APROVADO; commit `feat(painel): agentes próprios e propostas de arquivo`.

### Task 10: prova de ponta a ponta com a IA local

**Files:** nenhum código; registro no ledger.

- [ ] **Step 1:** num repositório temporário com `A.java` contendo um `catch` vazio e `recognitor.yml` com `testes: "true"`, rodar `recognitor .` e depois `recognitor corrigir <tmp> --agente local`. Esperado: código 0, A.java sem o `catch` vazio, log do lote com os passos, histórico com `tokens_entrada` abaixo de 20 mil.
- [ ] **Step 2:** `recognitor <tmp>` → o achado sumiu.
- [ ] **Step 3:** anotar no ledger tokens, passos e tempo.

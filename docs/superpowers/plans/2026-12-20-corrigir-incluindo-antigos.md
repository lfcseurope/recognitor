# Corrigir incluindo os antigos — plano de implementação

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `corrigir --incluir-antigos` (CLI e painel) corrige novos e antigos, em lotes retomáveis, com passada mecânica OpenRewrite; `linha-de-base --encolher`.

**Architecture:** o relatório passa a listar os antigos; `Lotes` divide os achados por arquivo; `Progresso` guarda os lotes feitos na pasta do relatório; `PassadaMecanica` roda o OpenRewrite pelo Maven do projeto; `Correcao.executarComAntigos` orquestra (mecânica → revisão → lotes → revisão) recebendo um `Revisor`.

**Tech Stack:** Java 25, Maven, Jackson, JUnit 5; OpenRewrite `rewrite-maven-plugin` no host.

**Spec:** `docs/superpowers/specs/2026-12-20-corrigir-incluindo-antigos-design.md`

## Global Constraints

- Lote: arquivos inteiros, até **150** achados; arquivo com mais vira lote sozinho; ordem por caminho.
- Prazo por lote: o `Correcao.PRAZO` de hoje (60 minutos). Travas de hoje valem em cada lote (commit ou configuração → recusa e para tudo).
- Lote que falha ou não muda nada: registra e segue; não é marcado como feito.
- Exceções aceitas nunca vão ao agente. Segredos nunca entram na linha de base.
- Tarefa do agente proíbe mudar rotas HTTP, campos JSON, tabelas/colunas e API usada por outros módulos.
- `--encolher` só remove impressões.
- Checkstyle Google (chaves, linha 120, text block), PMD: o próprio código novo passa no Recognitor.

## Review Focus

- Relatório antigo, sem a lista `antigos` (revisão feita antes desta versão): corrigir com `--incluir-antigos` só usa os novos e avisa, sem erro.
- Projeto sem `pom.xml` ou sem achado Java: a passada mecânica é pulada sem erro.
- Maven falha (sem rede, build quebrado): registra no histórico e segue com o agente.
- Retomar com relatório cujo progresso lista lotes que já não existem: ignora as assinaturas desconhecidas.
- Linha de base ausente no `--encolher`: mensagem clara, código 3, nada criado.

---

### Task 1: o relatório lista os antigos

**Files:** Modify `src/main/java/dev/recognitor/nucleo/Relatorio.java`; Test `src/test/java/dev/recognitor/nucleo/RelatorioTest.java`

**Interfaces:** Produces: `relatorio.json` → `"antigos": [ {utilitario, regra, severidade, categoria, arquivo, linha, mensagem, [excecao_aceita]} ]`, ordenados como `novos`.

- [ ] Teste `jsonListaOsAntigosComoOsNovos`: relatório com 1 novo e 1 antigo → `antigos.size()==1`, `antigos[0].arquivo` igual ao do antigo, `antigos_por_utilitario` mantido.
- [ ] Rodar `mvn -q test -Dtest=RelatorioTest` → FAIL.
- [ ] Em `json(...)`: `achados(raiz.putArray("antigos"), ordenados(s.antigos()), excecoes)`.
- [ ] Rodar → PASS.

### Task 2: lotes e progresso

**Files:** Create `src/main/java/dev/recognitor/correcao/Lotes.java`, `src/main/java/dev/recognitor/correcao/Progresso.java`; Test `src/test/java/dev/recognitor/correcao/LotesTest.java`

**Interfaces:**
- `record Lote(List<String> arquivos, List<JsonNode> achados)` com `String assinatura()` (sha256 dos arquivos unidos por `\n`, via `Leitores.sha256`).
- `static List<Lote> Lotes.dividir(List<JsonNode> achados, int maximo)`.
- `Progresso.ler(Path pastaRelatorio)`, `boolean feito(Lote)`, `void marcar(Lote)` (grava `correcao-progresso.json`: `{"feitos":[assinatura…]}` na hora).

- [ ] Testes: `agrupaPorArquivoEmOrdemDeCaminho` (B.java, A.java, A.java com máximo 150 → 1 lote, arquivos `[A.java, B.java]`); `naoPassaDoMaximoSemPartirArquivo` (A com 2, B com 2, máximo 3 → 2 lotes); `arquivoMaiorQueOMaximoViraLoteSozinho` (A com 5, máximo 3 → 1 lote com 5); `progressoSobreviveAReleitura` (marcar, ler de novo → feito); `progressoIgnoraAssinaturaDesconhecida`.
- [ ] Rodar `mvn -q test -Dtest=LotesTest` → FAIL (classes não existem).
- [ ] Implementar.
- [ ] Rodar → PASS.

### Task 3: passada mecânica

**Files:** Create `src/main/java/dev/recognitor/correcao/PassadaMecanica.java`; Test `src/test/java/dev/recognitor/correcao/PassadaMecanicaTest.java`

**Interfaces:**
- `PassadaMecanica(Executor ex)`.
- `static List<Path> raizes(Path projeto, Collection<String> arquivosJava)`: pom mais próximo de cada arquivo (sem sair do projeto), sobe enquanto o `pom.xml` do pai tem `<module>NOME</module>` com o nome da pasta; sem duplicatas, ordenadas.
- `static List<String> comando(Path raiz)`: `mvn -B -q org.openrewrite.maven:rewrite-maven-plugin:<VERSAO_PLUGIN>:run -Drewrite.recipeArtifactCoordinates=org.openrewrite.recipe:rewrite-static-analysis:<VERSAO_RECEITAS> -Drewrite.activeRecipes=<RECEITAS> -f <raiz>/pom.xml`; versões e receitas são constantes públicas (versões: as que o Maven resolveu no teste do Tantum; receitas validadas na Task 6).
- `boolean rodar(Path projeto, List<Path> raizes, Path log)`: `true` se todas saíram 0; prazo 30 minutos por raiz.

- [ ] Testes: `raizSobeAteOAgregadorQueDeclaraOModulo` (p/pom.xml com `<module>m</module>`, p/m/pom.xml, p/m/src/A.java → `[p]`); `paiQueNaoDeclaraNaoEhRaiz` (como o Tantum: raiz com `../x` → fica no filho); `semPomNaoHaRaiz`; `comandoUsaAsReceitasFixas`.
- [ ] FAIL → implementar → PASS.

### Task 4: orquestração na Correcao

**Files:** Modify `src/main/java/dev/recognitor/correcao/Correcao.java`; Test `CorrecaoTest.java`

**Interfaces:**
- `interface Revisor { Path revisar(Path projeto) throws IOException; }` (aninhada em `Correcao`; devolve a pasta do relatório novo).
- `static String tarefa(JsonNode relatorio, List<JsonNode> achados, String lote)`; a `tarefa(JsonNode)` de hoje delega com os novos e `""`. Regras acrescentam: mexer só nos arquivos do lote (salvo quem usa algo renomeado) e não mudar contratos.
- `static List<JsonNode> achadosComAntigos(JsonNode relatorio)`: novos + antigos, sem exceções aceitas.
- `int executarComAntigos(Path projeto, Agente agente, Path pastaRelatorio, String origem, Revisor revisor, PassadaMecanica mecanica, Saida saida)`: códigos como `executar` (0 algum lote corrigiu, 1 recusa, 3 nenhum lote corrigiu, 4 nada a corrigir). Fluxo do spec; a passada mecânica só roda se `progresso` está vazio (primeira rodada) e há raízes; depois dela prepara (`git add -u`) e troca `pastaRelatorio` pela do `revisor`. Saída: `lote N de T: K achados em M arquivos — <resultado>`. Relatório sem `antigos` → avisa "relatório sem a lista de antigos: revise de novo" e segue só com os novos.
- Extrair do `executar` atual um `rodarLote(...)` privado usado pelos dois.

- [ ] Testes: `comAntigosMandaOsAntigosAoAgente`; `loteFeitoNaoRodaDeNovo` (rodar duas vezes, agente chamado uma vez só no total por lote); `recusaParaTodosOsLotes` (agente comita no 1º de 2 lotes → código 1, 1 chamada); `loteQueFalhaNaoEhMarcado`; `relatorioSemAntigosAvisaESegue`; `semPomPulaAPassadaMecanica` (revisor não é chamado antes dos lotes).
- [ ] FAIL → implementar → PASS, e `mvn -q test` todo verde.

### Task 5: linha de comando e painel

**Files:** Modify `Recognitor.java` (USO, `corrigir`), `painel/Rotinas.java`, `painel/RotinasPadrao.java`, `painel/ServidorPainel.java`, `src/main/resources/painel/painel.html`, `README.md`, `skill/` (texto do corrigir); Tests `PainelTest.java`

**Interfaces:** `Rotinas.corrigir(String agente, boolean antigos)`; corpo do POST `/corrigir` aceita `"antigos": true`; HTML: `<label><input type="checkbox" id="antigos"> incluir achados antigos (dívida)</label>` no fieldset do Corrigir; CLI: flag `--incluir-antigos` (sem valor), resto como hoje. O revisor da CLI e do painel: `Lancador.padrao().revisar(projeto, opções do pedido)` e depois `Correcao.ultimoRelatorio(dados, projeto)`.

- [ ] Teste `corrigirRepassaOsAntigos` no PainelTest (POST com `antigos:true` → rotina falsa recebe `true`).
- [ ] FAIL → implementar → PASS.

### Task 6: encolher a linha de base, validação no Tantum, publicação

**Files:** Modify `LinhaDeBase.java`, `Recognitor.java`; Test `LinhaDeBaseTest.java`

**Interfaces:** `static int LinhaDeBase.encolher(Path arquivo, Path proposta)`: mantém só impressões presentes na proposta; devolve quantas saíram; arquivo ausente → `IllegalArgumentException`. CLI `recognitor linha-de-base <caminho> --encolher` usa a proposta do último relatório.

- [ ] Testes `encolherSoRemove` (base {a,b}, proposta {b,c} → base {b}, devolve 1), `encolherSemBaseFalha`.
- [ ] FAIL → implementar → PASS.
- [ ] Validar receitas no Tantum (worktree descartável): `run` com a lista e conferir que o build e os testes do Aptus continuam passando; fixar versões.
- [ ] `mvn verify -Pdocker`; `recognitor .` aprovado; `recognitor publicar . --modo commit`; push; PR com base em `fix/corrigir-todos-os-achados`.

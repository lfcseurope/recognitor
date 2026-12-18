# Recognitor — plano de implementação

> **Para quem executar:** use superpowers:subagent-driven-development ou superpowers:executing-plans, tarefa por tarefa.
> Os passos usam caixas (`- [ ]`) para acompanhar.

**Objetivo:** um app de uso geral que faz o code review de publicação. Ele monta na hora uma imagem Docker com os 7
utilitários atualizados, analisa exatamente o que vai ser commitado, dá o veredito por uma régua fixa e trava o git:
nenhum commit sem aprovação.

**Arquitetura:** um único jar Java com vários subcomandos.
- `recognitor <caminho>`: o **lançador** no host. Exporta o conteúdo preparado no git, monta a imagem, roda o container
  e guarda a aprovação.
- `recognitor runner`: o **runner**, dentro do container. Compila o Java, roda os utilitários, normaliza os achados,
  aplica a linha de base e a régua e escreve o relatório.
- `recognitor conferir`: usado pelos ganchos do git.
- `recognitor instalar-trava`: instala os ganchos.
- `recognitor mcp`: o servidor MCP assíncrono, por stdio.

O núcleo (achados, leitores, régua, linha de base e relatório) é Java puro e testado sem Docker.

**Tecnologia:** Java 25, Maven 3.9, Jackson (JSON), SnakeYAML (`recognitor.yml`), JUnit 5, Docker 29, imagem base
`eclipse-temurin:25-jdk`.

**Spec:** `docs/design.md` (mesmo repositório).

## Restrições globais

- Repositório `/home/lewis/Projetos/recognitor`, pacote raiz `dev.recognitor`, identificadores e mensagens em
  português do Brasil.
- Java 25 (`maven.compiler.release` 25), um único módulo Maven, jar executável `target/recognitor.jar` (shade).
- Severidades normalizadas: `critica | alta | media | baixa | info`.
- Códigos de saída do comando: **0** aprovado, **1** reprovado, **2** incompleto, **3** erro do Recognitor.
- Análise com `--network none`. O container nunca recebe `~/.claude`, `~/.ssh`, `~/.config/gh`, `.env` externos nem
  o socket do Docker. O projeto é montado só para leitura.
- Limite de 20 minutos por utilitário e de 60 minutos por revisão. Uma revisão por vez em todo o host.
- O relatório nunca contém o valor de um segredo: só os 4 primeiros caracteres e o tamanho, e o hash SHA-256 para a
  lista de falsos positivos. O bruto do TruffleHog nunca é gravado.
- Saída em `~/.local/share/recognitor/<projeto>/<AAAA-MM-DD-HHMM>/`, aprovações em
  `~/.local/share/recognitor/aprovacoes/`.
- **Commits (regra do dono):** nenhum commit sem passar pelo Recognitor, e o dono só faz commits grandes. Por isso,
  **as tarefas não fazem commit**: o trabalho fica no branch `main` sem commits novos até a Tarefa 10. Lá, o próprio
  Recognitor revisa o repositório e o trabalho todo vira um commit só. Quem executar com ledger usa o
  `git stash create` de cada tarefa como marca, no lugar de commits.

## Foco da revisão

Situações que os testes das tarefas precisam cobrir, porque são as que mais afetam quem usa:

1. **Caminho do projeto com espaço e acento** (ex.: `~/Projetos/Meu Projeto Ação`). O lançador, o runner e os ganchos
   funcionam. Teste em `LancadorTest` e `TravaGitTest`.
2. **Projeto Java cujas dependências não estão no `~/.m2`.** O SpotBugs fica INCOMPLETO com o motivo "dependência fora
   do cache", e os outros 6 utilitários rodam normalmente. Teste em `RunnerTest`.
3. **Repositório sem remoto, sem commits ou sem git.** Respectivamente: o histórico inteiro vai para o TruffleHog;
   analisa só o index; analisa a pasta com o aviso. Teste em `LancadorTest`.
4. **`node_modules`, `target`, `build`, `dist` e `.git` grandes dentro do projeto.** Ficam fora da análise por padrão,
   sem estourar o tempo. Teste em `RunnerTest`.
5. **Segredo presente.** Nenhum arquivo da pasta de saída contém o valor inteiro. Teste em `RelatorioTest`, que procura
   o valor plantado em todos os arquivos gerados.

---

### Tarefa 1: esqueleto, achados e leitores dos 7 utilitários

**Arquivos:**
- Criar: `pom.xml`, `bin/recognitor` (script: `exec java -jar "$(dirname "$(readlink -f "$0")")/../target/recognitor.jar" "$@"`)
- Criar: `src/main/java/dev/recognitor/nucleo/Achado.java`, `Utilitario.java`, `Leitores.java`
- Testar: `src/test/java/dev/recognitor/nucleo/LeitoresTest.java` com amostras reais pequenas em
  `src/test/resources/amostras/` (`semgrep.json`, `trivy.json`, `bearer.json`, `trufflehog-fs.jsonl`,
  `trufflehog-git.jsonl`, `checkstyle.xml`, `pmd.json`, `spotbugs.xml`)

**Interfaces:**
- Produz:
  - `record Achado(Utilitario utilitario, String regra, String severidade, String categoria, String arquivo, int linha, String mensagem, String trecho, String hashSegredo)`.
    - `categoria` vale: `segredo | seguranca | dependencia | configuracao | ma_pratica | bug`.
    - `trecho` é a linha de código, ou `pacote@versao` nas dependências.
    - `hashSegredo` é o SHA-256 do valor, só nos segredos; nos demais é `null`.
  - `enum Utilitario { SEMGREP, TRIVY, BEARER, TRUFFLEHOG, CHECKSTYLE, PMD, SPOTBUGS }`, com `boolean soJava()`, que é
    true para CHECKSTYLE, PMD e SPOTBUGS.
  - `static List<Achado> Leitores.ler(Utilitario u, String saida)`.

Os leitores partem de `/tantum/codigo/tantum-ratio/ratio-oficina/src/main/java/com/tantum/ratio/oficina/Revisao.java`
(métodos `ler`, `sev`, `sevPrioridade`, `mascarar`, `xml`). Mudanças em relação a esse código:
- preencher `categoria`:
  - Trivy: vulnerabilidade → `dependencia`, configuração → `configuracao`, segredo → `segredo`;
  - Semgrep e Bearer → `seguranca`;
  - TruffleHog → `segredo`;
  - Checkstyle e PMD → `ma_pratica`;
  - SpotBugs → `bug`;
- TruffleHog também em modo git, lendo `/SourceMetadata/Data/Git/file` e `/line` além do modo `Filesystem`;
- `hashSegredo` a partir de `Raw`, que é descartado em seguida.

- [ ] **Passo 1: escrever os testes que falham**

  - `semgrepViraSegurancaComSeveridadeNormalizada`: a amostra tem 1 resultado `ERROR`, que vira
    `alta`/`seguranca`, com a linha correta.
  - `trivySeparaDependenciaConfiguracaoESegredo`: 1 vuln `CRITICAL` vira `critica`/`dependencia` com `trecho`
    `"log4j-core@2.14.1"`; 1 misconfig; 1 segredo com a mensagem terminando em `(valor omitido)`.
  - `trufflehogNaoGuardaOValor`: o leitor nos dois modos dá `categoria` `segredo` e `hashSegredo` igual ao SHA-256 hex
    do `Raw` da amostra. Nenhum campo do `Achado` contém o `Raw` inteiro.
  - `pmdECheckstyleSaoMaPratica` e `spotbugsPrioridade1EhAlta`.
  - `saidaVaziaDaListaVazia`: `""` em cada utilitário dá lista vazia, sem exceção.

- [ ] **Passo 2:** `mvn -q test -Dtest=LeitoresTest`. Esperado: falha de compilação (as classes não existem).
- [ ] **Passo 3:** implementar `Achado`, `Utilitario` e `Leitores` conforme as interfaces.
- [ ] **Passo 4:** `mvn -q test -Dtest=LeitoresTest`. Esperado: todos passam.

### Tarefa 2: configuração do projeto e a régua

**Arquivos:**
- Criar: `src/main/java/dev/recognitor/nucleo/Config.java`, `Regua.java`, `Veredito.java`, `Execucao.java`
- Testar: `src/test/java/dev/recognitor/nucleo/ReguaTest.java`, `ConfigTest.java`

**Interfaces:**
- Consome: `Achado` e `Utilitario` (Tarefa 1).
- Produz:
  - `record Execucao(Utilitario u, Estado estado, String motivo, Duration duracao, String versao)`, com
    `enum Estado { RODOU, NAO_SE_APLICA, FALHOU }`.
  - `record FalsoPositivo(String arquivo, String hash, String motivo)`.
  - `static Config Config.ler(Path raizProjeto)`. Sem `recognitor.yml` devolve `Config.padrao()`.
  - Métodos de `Config`:
    - `boolean soRelatorio(Utilitario u)`, que só vale para CHECKSTYLE e PMD;
    - `String severidadeQueReprova(Utilitario u)`, padrão `alta`;
    - `String regras(Utilitario u)`;
    - `List<String> ignorar()`;
    - `List<FalsoPositivo> falsosPositivos()`.
  - `record Veredito(Estado estado, List<String> motivos)`, com `enum Estado { APROVADO, REPROVADO, INCOMPLETO }` e
    `int codigoSaida()`, que dá 0, 1 ou 2.
  - `static Veredito Regua.julgar(List<Achado> novos, List<Achado> todos, List<Execucao> execucoes, Config c)`.

**Régua** (do design, seção "A régua"). Reprova quando aparece:
- qualquer achado `segredo` em `todos`, inclusive os antigos, menos os da lista de falsos positivos (mesmo `arquivo` e
  mesmo `hashSegredo`);
- `seguranca` ou `configuracao` novo com severidade ≥ `severidadeQueReprova` (padrão: alta);
- `dependencia` com severidade `critica` em `todos`, mesmo antiga;
- `ma_pratica` nova de **qualquer** severidade, salvo quando `soRelatorio`;
- `bug` novo com severidade `alta` (prioridade 1).

Qualquer `Execucao` com estado `FALHOU` resulta em INCOMPLETO, que só fica atrás de REPROVADO.

**`recognitor.yml`:**

```yaml
checkstyle: { modo: reprovar | so_relatorio, regras: caminho.xml }
pmd: { modo: reprovar | so_relatorio, regras: "rulesets/java/quickstart.xml" }
semgrep: { reprova_a_partir_de: alta, regras: p/default }
ignorar: [node_modules, target, build, dist, .git]
falsos_positivos:
  - { arquivo: src/test/resources/chave-exemplo.pem, hash: "<sha256>", motivo: "chave de teste" }
```

- **Recusas:** `ConfigTest.recusaAfrouxarSegredoEDependencia`. Chaves como `segredos: so_relatorio` ou
  `dependencia: { reprova_a_partir_de: alta }` dão `IllegalArgumentException`, com mensagem que cita a regra do dono.
- **Falsos positivos sem curinga:** um item cujo `arquivo` contém `*` ou cujo `hash` está vazio dá
  `IllegalArgumentException`.

- [ ] **Passo 1: escrever os testes que falham**

  - `ReguaTest.segredoAntigoReprova`
  - `falsoPositivoListadoNaoReprova`
  - `falsoPositivoComHashDiferenteReprova`
  - `dependenciaCriticaAntigaReprova`
  - `dependenciaAltaNaoReprova`
  - `checkstyleNovoBaixoReprovaPorPadrao`
  - `checkstyleSoRelatorioNaoReprova`
  - `pmdAntigoNaoReprova`
  - `spotbugsPrioridade2NaoReprova`
  - `utilitarioQueFalhouDaIncompleto`
  - `naoSeAplicaNaoDaIncompleto`
  - `semAchadosAprova` (`codigoSaida()==0`)
  - `ConfigTest.padraoSemArquivo`, `recusaAfrouxarSegredoEDependencia` e `recusaCuringaNoFalsoPositivo`

- [ ] **Passo 2:** `mvn -q test -Dtest='ReguaTest,ConfigTest'`. Esperado: falha.
- [ ] **Passo 3:** implementar.
- [ ] **Passo 4:** os mesmos testes passam.

### Tarefa 3: linha de base

**Arquivos:**
- Criar: `src/main/java/dev/recognitor/nucleo/LinhaDeBase.java`
- Testar: `src/test/java/dev/recognitor/nucleo/LinhaDeBaseTest.java`

**Interfaces:**
- Consome: `Achado`.
- Produz:
  - `static String LinhaDeBase.impressao(Achado a)`: SHA-256 hex de `utilitario|regra|arquivo|trechoNormalizado`.
    `trechoNormalizado` é o `trecho` sem espaços nas pontas e com os espaços internos reduzidos a um. **A linha não
    entra.**
  - `static LinhaDeBase ler(Path arquivo)`. Arquivo ausente dá uma base vazia.
  - `Separacao separar(List<Achado> achados)`, com `record Separacao(List<Achado> novos, List<Achado> antigos)`.
  - `static void gravarProposta(List<Achado> achados, Path arquivo)`. Formato:
    `{"versao":1,"impressoes":[{"impressao","utilitario","regra","arquivo"}]}`, **sem os segredos**.
  - Caminho no projeto: `.recognitor/linha-de-base.json`.

- [ ] **Passo 1: escrever os testes que falham**

  - `mesmoAchadoEmOutraLinhaContinuaAntigo`
  - `trechoMudadoViraNovo`
  - `propostaNaoTemSegredo`
  - `semArquivoTudoENovo`
  - `dependenciaUsaPacoteEVersao`: mesma CVE com a versão trocada vira nova.

- [ ] **Passo 2:** `mvn -q test -Dtest=LinhaDeBaseTest`. Esperado: falha.
- [ ] **Passo 3:** implementar.
- [ ] **Passo 4:** os testes passam.

### Tarefa 4: relatório

**Arquivos:**
- Criar: `src/main/java/dev/recognitor/nucleo/Relatorio.java`
- Testar: `src/test/java/dev/recognitor/nucleo/RelatorioTest.java`

**Interfaces:**
- Consome: `Achado`, `Execucao`, `Veredito`, `LinhaDeBase.Separacao`, `Config`.
- Produz:
  - `static void Relatorio.escrever(Path pasta, Cabecalho c, Veredito v, List<Execucao> ex, LinhaDeBase.Separacao s, List<Achado> falsosPositivosAceitos)`;
  - `record Cabecalho(String projeto, String arvore, Instant quando, String solicitante, boolean imagemReusada)`.
  - Arquivos gerados: `relatorio.md`, `relatorio.json` e `linha-de-base-proposta.json`. A pasta `brutos/` é escrita
    pelo runner (Tarefa 5), não aqui.

**`relatorio.md`**, na ordem:
1. uma linha com o veredito;
2. projeto, árvore, data, solicitante e versões dos utilitários;
3. **"Motivos"**, os de `Veredito.motivos`;
4. **"Refatorar agora"**: os novos `ma_pratica` (vazia se `soRelatorio`);
5. **"Novos achados"**, por gravidade, no formato `arquivo:linha — regra — mensagem`;
6. **"Utilitários que não rodaram"**;
7. **"Falsos positivos aceitos"**;
8. **"Dívida"**: contagem dos antigos por utilitário.

**`relatorio.json`:** os mesmos campos, com as chaves em português (`veredito`, `motivos`, `execucoes`, `novos`,
`antigos_por_utilitario`, `falsos_positivos_aceitos`, `cabecalho`).

- [ ] **Passo 1: escrever os testes que falham**

  - `mdTemAsSecoesNaOrdem`
  - `jsonRelidoTemOMesmoVeredito`
  - `refatorarAgoraSoComMaPratica`
  - `nenhumArquivoTemOSegredo`: planta um `Achado` de segredo vindo de um `Raw` conhecido de 40 caracteres e procura
    o valor inteiro em todos os arquivos da pasta. Não pode aparecer.

- [ ] **Passo 2:** `mvn -q test -Dtest=RelatorioTest`. Esperado: falha.
- [ ] **Passo 3:** implementar.
- [ ] **Passo 4:** os testes passam.

### Tarefa 5: runner (dentro do container)

**Arquivos:**
- Criar: `src/main/java/dev/recognitor/runner/Runner.java`, `Comandos.java`, `CompilacaoJava.java`,
  `src/main/java/dev/recognitor/comum/Executor.java`
- Testar: `src/test/java/dev/recognitor/runner/RunnerTest.java`, com um `Executor` falso

**Interfaces:**
- Consome: as Tarefas 1 a 4.
- Produz:
  - `interface Executor { Resultado rodar(List<String> comando, Path dir, Duration prazo, Path stdout) }` e
    `record Resultado(int codigo, boolean estourou, String stderrFim)`.
  - Implementação real: `ProcessoExecutor`, que roda sem shell.
  - `int Runner.executar(Opcoes o, Executor ex)`, que devolve o código de saída.
  - `record Opcoes(Path projeto, Path saida, Path m2, Path repoGit, String baseHistorico, String solicitante, String projetoNome, String arvore)`.
  - Linha de comando: `recognitor runner --projeto /trabalho/projeto --saida /saida --m2 /m2ro --repo-git /repo.git --base <ref|vazio> --solicitante x --nome x --arvore x`.
  - `static List<String> Comandos.de(Utilitario u, Path alvo, Path relatorio, Config c, Path regrasSemgrep)`. Parte de
    `Revisao.comando`, com estas mudanças:
    - Semgrep: `--config /opt/recognitor/regras/semgrep-default.yml` quando a regra for `p/default` (ou o arquivo
      `p/<nome>` equivalente baixado na imagem), mais `--exclude` para cada item de `ignorar`;
    - Trivy: `--skip-db-update --skip-java-db-update --offline-scan` e `--skip-dirs` para cada item de `ignorar`;
    - TruffleHog: `filesystem` na cópia e, havendo `--repo-git`,
      `git file:///repo.git --since-commit <base> --branch HEAD`.

**Comportamento:**
1. Copia o projeto para `/tmp/copia`, sem os itens de `ignorar`. O padrão de `ignorar` vale mesmo sem o
   `recognitor.yml`.
2. **Java:** se houver `pom.xml`, compila cada **pom de topo** (um `pom.xml` sem outro `pom.xml` nas pastas acima dele,
   dentro do projeto) com:

   `mvn -B -q -o -s /opt/recognitor/settings-offline.xml compile -DskipTests`

   O `settings-offline.xml` (Tarefa 6) usa `/tmp/m2` como repositório local e `file:///m2ro` como espelho de tudo. Se
   a compilação falhar, o SpotBugs fica `FALHOU`, com o motivo "dependência fora do cache" quando o stderr tiver
   `offline` ou `Could not resolve`, e "não compilou" nos demais casos. O SpotBugs recebe todos os `target/classes`.
3. **Sem `pom.xml` e sem `.java`:** CHECKSTYLE, PMD e SPOTBUGS ficam `NAO_SE_APLICA`.
4. Roda os utilitários **um por vez**, com prazo de 20 minutos cada e total de 60. Os relatórios brutos vão para
   `/saida/brutos/`, **menos o do TruffleHog**.
5. Calcula a linha de base a partir de `/tmp/copia/.recognitor/linha-de-base.json`, julga, escreve o relatório e grava
   `/saida/veredito.json` com `{"estado","codigo"}`.

- [ ] **Passo 1: escrever os testes que falham** (o `Executor` falso devolve as amostras da Tarefa 1)

  - `projetoSemJavaPulaOsTresDeJava`
  - `compilacaoOfflineSemDependenciaDaIncompletoSoNoSpotbugs`: o Foco da revisão, item 2.
  - `ignorarPadraoNaoCopiaNodeModules`: o Foco, item 4.
  - `utilitarioQueEstouraOPrazoFicaFalhou`
  - `brutoDoTrufflehogNaoEhGravado`
  - `pomsDeTopoSaoOsSemPomAcima`: com `a/pom.xml`, `a/b/pom.xml` e `c/pom.xml`, compila `a` e `c`.
  - `trufflehogGitUsaABaseQuandoHaRepo`
  - `vereditoJsonTemOCodigo`

- [ ] **Passo 2:** `mvn -q test -Dtest=RunnerTest`. Esperado: falha.
- [ ] **Passo 3:** implementar.
- [ ] **Passo 4:** os testes passam.

### Tarefa 6: a imagem (montada na hora, com tudo atualizado)

**Arquivos:**
- Criar: `imagem/Dockerfile`, `imagem/instalar-utilitarios.sh`, `imagem/settings-offline.xml`,
  `imagem/checkstyle-recognitor.xml`
- Testar: `src/test/java/dev/recognitor/ImagemIT.java`, com a tag JUnit `docker`, que **não** roda no `mvn test`
  comum: `mvn -q verify -Pdocker`

**Decisões fixadas:**
- **Base:** `eclipse-temurin:25-jdk`, mais `maven`, `git`, `python3`/`pipx` (Semgrep), `curl` e `jq`.
- **Versões:** o `instalar-utilitarios.sh` busca sempre a **última versão**:
  - Semgrep: `pipx install semgrep`;
  - Trivy, Bearer, TruffleHog, PMD e SpotBugs: o release mais recente pela API do GitHub
    (`/repos/<dono>/<repo>/releases/latest`);
  - Checkstyle: o jar `-all` do release mais recente.
- **Na construção, tudo que a análise precisa sem rede:**
  - as regras `p/default` do Semgrep, de `https://semgrep.dev/c/p/default`, em
    `/opt/recognitor/regras/semgrep-default.yml`;
  - `trivy image --download-db-only` e `trivy image --download-java-db-only`.
- **Versões registradas:** o script grava `/opt/recognitor/versoes.json`, com `{utilitario: versao}`.
- **`checkstyle-recognitor.xml`:** o `google_checks.xml` da mesma versão, com estas mudanças:
  - sem `Indentation`, sem `CustomImportOrder` e sem `JavadocParagraph` nem `MissingJavadoc*`;
  - `LineLength` em 120;
  - todos os módulos com `severity="warning"`, porque a régua reprova qualquer gravidade.
- O jar do Recognitor é copiado para `/opt/recognitor/recognitor.jar`, e `ENTRYPOINT ["java","-jar","/opt/recognitor/recognitor.jar"]`.

- [ ] **Passo 1: escrever os testes que falham**

  - `ImagemIT.constroiComOsSeteUtilitarios`: `docker build --pull --no-cache` termina, e
    `docker run --rm --network none <img> runner --versoes` mostra os 7 nomes com uma versão cada.
  - `ImagemIT.semgrepETrivyRodamSemRede`: os dois rodam num projeto mínimo com `--network none`, com saída 0.

- [ ] **Passo 2:** `mvn -q verify -Pdocker -Dit.test=ImagemIT`. Esperado: falha.
- [ ] **Passo 3:** escrever o Dockerfile e os scripts; acrescentar ao Runner a opção `--versoes`, que lê o
  `versoes.json`.
- [ ] **Passo 4:** o mesmo comando passa. Registrar no ledger o tempo de construção da imagem.

### Tarefa 7: o lançador (host) e o comando `recognitor`

**Arquivos:**
- Criar: `src/main/java/dev/recognitor/Recognitor.java` (subcomandos), `src/main/java/dev/recognitor/lancador/Lancador.java`,
  `Git.java`, `Docker.java`, `TravaUnica.java`
- Testar: `src/test/java/dev/recognitor/lancador/LancadorTest.java`, com um repositório git temporário de verdade e um
  `Executor` falso para o Docker

**Interfaces:**
- Consome: `Executor` (Tarefa 5) e `Veredito` (Tarefa 2).
- Produz:
  - `int Lancador.revisar(Path projeto, Opcoes o)`, com `record Opcoes(String solicitante, boolean reusar, String commit)`;
  - `String Git.arvoreDoIndex(Path repo)` (`git write-tree`);
  - `String Git.arvoreDoCommit(Path repo, String ref)`;
  - `Optional<String> Git.baseDoHistorico(Path repo)`: `@{upstream}`, ou vazio se não houver remoto;
  - `void Git.exportar(Path repo, String arvore, Path destino)` (`git archive <arvore> | tar -x`);
  - `TravaUnica.adquirir()`, sobre `~/.local/share/recognitor/trava.lock`. Se já estiver ocupada, lança
    `OcupadoException`, com o projeto e a hora da revisão em andamento.

**Comportamento:**
1. Adquire a trava única.
2. Calcula a árvore: a do index ou a de `--commit`.
3. Exporta para uma pasta temporária.
4. Monta a imagem:
   `docker build --pull --no-cache -t recognitor:<carimbo> <pasta com imagem/ + jar>`.
   Com `--reusar`, aproveita a última imagem de menos de 24 horas e marca `imagemReusada`.
5. Roda o container:
   ```
   docker run --rm --network none --cap-drop ALL --security-opt no-new-privileges \
     -v <export>:/trabalho/projeto:ro -v ~/.m2/repository:/m2ro:ro -v <repo>/.git:/repo.git:ro \
     -v <saida>:/saida recognitor:<carimbo> runner …
   ```
6. Remove a imagem (`docker rmi`), a não ser que ela tenha sido reusada.
7. Imprime o resumo no formato do design e devolve o código do `veredito.json`.

Erros do próprio Recognitor dão o código 3. **Sem git:** exporta a pasta como está, sem `/repo.git`, e avisa.

- [ ] **Passo 1: escrever os testes que falham**

  - `exportaSoOIndex`: um arquivo alterado e não preparado não vai para o export.
  - `semRemotoUsaHistoricoInteiro`
  - `semCommitsAnalisaOIndex`
  - `semGitAnalisaAPastaEAvisa`
  - `caminhoComEspacoEAcento`: o Foco, item 1.
  - `comandoDockerTemAsTravas`: o comando montado contém `--network none`, `:ro` no projeto e não contém `.ssh`,
    `.claude`, `docker.sock` nem `.env`.
  - `segundaRevisaoAoMesmoTempoEhRecusada`
  - `imagemRemovidaNoFim`
  - `codigoDeSaidaVemDoVeredito`

- [ ] **Passo 2:** `mvn -q test -Dtest=LancadorTest`. Esperado: falha.
- [ ] **Passo 3:** implementar.
- [ ] **Passo 4:** os testes passam.

### Tarefa 8: aprovações e a trava no git

**Arquivos:**
- Criar: `src/main/java/dev/recognitor/lancador/Aprovacoes.java`, `TravaGit.java`
- Modificar: `Lancador.java`, para gravar a aprovação quando o veredito for APROVADO
- Testar: `src/test/java/dev/recognitor/lancador/TravaGitTest.java`, com um repositório temporário e os ganchos reais

**Interfaces:**
- Produz:
  - `void Aprovacoes.gravar(Path repo, String arvore, Path relatorio)`;
  - `boolean Aprovacoes.existe(Path repo, String arvore)`. O registro fica em
    `~/.local/share/recognitor/aprovacoes/<sha256 do caminho real do repo>/<arvore>.json`;
  - `void TravaGit.instalar(Path repo)`: escreve `.git/hooks/pre-commit` e `.git/hooks/pre-push`, com a marca
    `# recognitor`. Se já existir um gancho sem essa marca, recusa e explica;
  - os subcomandos `recognitor conferir --index` e `recognitor conferir --push`. O `--push` lê da entrada padrão as
    linhas do `pre-push` (`<ref local> <sha local> <ref remota> <sha remoto>`) e confere a árvore de cada commit novo.
    Saída 0 libera, 1 recusa, com a mensagem `Recognitor: este conteúdo não foi revisado. Rode: recognitor <caminho>`.

- [ ] **Passo 1: escrever os testes que falham**

  - `commitSemAprovacaoEhRecusado`
  - `commitComAprovacaoDaMesmaArvorePassa`
  - `mudancaDepoisDaRevisaoExigeNovaRevisao`
  - `pushDeCommitFeitoComNoVerifyEhRecusado`
  - `naoSobrescreveGanchoAlheio`
  - `caminhoComEspacoEAcento`: o Foco, item 1.
  - `conferirLevaMenosDeUmSegundo`

- [ ] **Passo 2:** `mvn -q test -Dtest=TravaGitTest`. Esperado: falha.
- [ ] **Passo 3:** implementar.
- [ ] **Passo 4:** os testes passam.

### Tarefa 9: servidor MCP assíncrono

**Arquivos:**
- Criar: `src/main/java/dev/recognitor/mcp/ServidorMcp.java`, `Trabalhos.java`
- Testar: `src/test/java/dev/recognitor/mcp/ServidorMcpTest.java`, com a entrada e a saída em memória e um `Lancador`
  falso

**Interfaces:**
- Consome: `Lancador.revisar` (Tarefa 7).
- Produz: `recognitor mcp`, um JSON-RPC 2.0 por stdio, uma mensagem por linha, com:
  - `initialize`, que responde `protocolVersion` igual ao pedido, `serverInfo {name:"recognitor"}` e
    `capabilities {tools:{}}`;
  - `tools/list` e `tools/call`.

**Ferramentas:**
- `recognitor.revisar {caminho, solicitante?, reusar?}`: começa a revisão numa thread e devolve na hora `{id}`. Se
  houver outra em andamento, devolve um erro de ferramenta (`isError`) com o `id` dela.
- `recognitor.situacao {id}`: devolve `{estado: montando|analisando|terminou|erro, veredito?, relatorio?}`.
- `recognitor.relatorio {id|pasta, gravidade_minima?, utilitario?}`: lê o `relatorio.json` e filtra.

- [ ] **Passo 1: escrever os testes que falham**

  - `initializeEListaTresFerramentas`
  - `revisarDevolveIdNaHora`: responde em menos de 1 segundo, com o lançador falso levando 5 segundos.
  - `situacaoMostraOVeredito`
  - `segundoRevisarEhRecusadoComOIdEmAndamento`
  - `relatorioFiltraPorGravidade`

- [ ] **Passo 2:** `mvn -q test -Dtest=ServidorMcpTest`. Esperado: falha.
- [ ] **Passo 3:** implementar.
- [ ] **Passo 4:** os testes passam.

### Tarefa 10: de ponta a ponta, a primeira revisão de si mesmo e o commit único

**Arquivos:**
- Criar: `src/test/resources/projetos/com-problemas/`, um projeto Maven mínimo com problemas plantados:
  - uma SQL montada por concatenação (Semgrep);
  - um `catch` vazio e um campo não usado (PMD);
  - uma linha de 150 caracteres (Checkstyle);
  - um null garantido (SpotBugs);
  - no `pom.xml`, a dependência `log4j-core 2.14.1` (Trivy, crítica);
  - um token falso com cara de real (TruffleHog).
- Criar: `src/test/resources/projetos/limpo/`.
- Criar: `src/test/java/dev/recognitor/PontaAPontaIT.java`, com a tag `docker`.
- Criar: `LEIAME.md`, que explica:
  - como instalar (`bin/recognitor` no `PATH`);
  - como usar e instalar a trava;
  - o `recognitor.yml`;
  - a linha de base;
  - como ligar no Claude Code (`claude mcp add recognitor -- recognitor mcp`, **só com o "sim" do dono**).
- Criar: `.recognitor/linha-de-base.json` do próprio repositório, se a primeira revisão achar achados antigos.

- [ ] **Passo 1: escrever os testes que falham**

  - `PontaAPontaIT.projetoComProblemasReprovaComCadaUtilitario`: código 1. O `relatorio.json` tem novos achados de
    SEMGREP, PMD, CHECKSTYLE, SPOTBUGS, TRIVY (`critica`) e TRUFFLEHOG, e nenhum arquivo da saída contém o token.
  - `PontaAPontaIT.projetoLimpoAprova`: código 0 e aprovação gravada.

- [ ] **Passo 2:** `mvn -q verify -Pdocker -Dit.test=PontaAPontaIT`. Esperado: falha.
- [ ] **Passo 3:** ajustar o que faltar.
- [ ] **Passo 4:** passa. Depois, `mvn -q test`: a suíte inteira verde.
- [ ] **Passo 5: a primeira publicação.**
  1. `git add -A`.
  2. `bin/recognitor .` sobre o próprio repositório.
  3. Se REPROVADO: o relatório vai para o dono. **Má prática (Checkstyle e PMD) se refatora na hora.** O resto, o
     dono decide quem corrige.
  4. Com APROVADO: `bin/recognitor instalar-trava .`.
  5. Um commit único (`feat: Recognitor, a rotina de publicação`). A trava confere a aprovação.
- [ ] **Passo 6:** perguntar ao dono antes de criar o repositório privado `lfcseurope/recognitor` no GitHub e fazer o
  push.

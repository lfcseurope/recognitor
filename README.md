# Recognitor

O code review de publicação: **nenhum commit sem passar por ele antes**.

Quem decide não é um modelo de IA. São 7 utilitários e uma régua fixa:

- Semgrep
- Trivy
- Bearer
- TruffleHog
- Checkstyle
- PMD
- SpotBugs (o sucessor do FindBugs)

Os utilitários ficam numa imagem Docker guardada, que só muda quando você pede (`recognitor atualizar`). A análise roda sem rede,
com o projeto só para leitura. O design completo está em [`docs/design.md`](docs/design.md).

## Instalar

Não há instalador: o Recognitor é um jar com um script de entrada. Requisitos: Linux (ou macOS), git, Java 25,
Maven 3.9 e Docker, com o seu usuário podendo rodar `docker` sem `sudo`.

### Com um agente de código

Cole o prompt abaixo no agente que você usa (Claude Code, Codex, Antigravity/agy, OpenCode ou outro com acesso ao
terminal). Ele confere o ambiente, pede licença antes de instalar qualquer coisa e para nas decisões que são suas.

```text
Instale o Recognitor (https://github.com/lfcseurope/recognitor) nesta máquina. Regras: não use sudo nem instale
pacotes do sistema sem me perguntar antes; não instale trava, skill ou MCP sem o meu "sim"; mostre o comando antes
de qualquer passo que mude o sistema; se algo falhar, pare e me mostre o erro.

1. Confira o ambiente e me mostre o que falta: git; Java 25 (java -version); Maven 3.9 ou mais novo (mvn -v);
   Docker rodando e utilizável sem sudo (docker info); ~/.local/bin no PATH. Para o que faltar, proponha a forma de
   instalar própria deste sistema e espere a minha resposta.
2. Clone o repositório em ~/Projetos/recognitor (ou na pasta que eu indicar) e rode: mvn -q package -DskipTests
3. Crie o link: ln -sfn ~/Projetos/recognitor/bin/recognitor ~/.local/bin/recognitor
4. Confira com: recognitor projetos   (deve responder sem erro, mesmo sem projetos)
5. Me pergunte, um por um, se quero:
   a) ligar o Recognitor como servidor MCP neste agente. O servidor é stdio, com o comando: recognitor mcp
      Use o jeito de configurar MCP deste agente (no Claude Code: claude mcp add recognitor -- recognitor mcp);
   b) instalar a skill (só no Claude Code): recognitor instalar-skill
   c) preparar algum projeto agora: recognitor iniciar <caminho>  (a linha de base é decisão minha: não use --sim)
6. No fim, me diga o que foi instalado, onde, e o que ficou de fora.
```

### À mão

```bash
git clone https://github.com/lfcseurope/recognitor ~/Projetos/recognitor
cd ~/Projetos/recognitor
mvn -q package -DskipTests
ln -sfn ~/Projetos/recognitor/bin/recognitor ~/.local/bin/recognitor
recognitor projetos            # confere a instalação
```

Para atualizar o próprio Recognitor: `git pull && mvn -q package -DskipTests` na pasta do repositório.

## Usar

```bash
git add -A                        # o Recognitor analisa exatamente o que está preparado
recognitor .                      # monta a imagem, analisa e mostra o resumo
recognitor . --commit HEAD        # analisa um commit que já existe
```

A revisão leva alguns minutos, por causa da montagem da imagem. O código de saída diz o veredito:

| Código | Veredito |
|---|---|
| 0 | aprovado |
| 1 | reprovado |
| 2 | incompleto (algum utilitário não rodou) |
| 3 | erro do próprio Recognitor |

O relatório fica em `~/.local/share/recognitor/<projeto>/<data>/`:

- `relatorio.md`, com as seções Motivos, **Refatorar agora**, Novos achados, Utilitários que não rodaram, Falsos
  positivos aceitos e Dívida;
- `relatorio.json`;
- `linha-de-base-proposta.json`;
- `brutos/`, com a saída de cada utilitário, menos a do TruffleHog, que nunca é gravada.

## A trava: nenhum commit sem o Recognitor

```bash
recognitor instalar-trava /caminho/do/projeto
```

Instala os ganchos `pre-commit` e `pre-push`:

- O `pre-commit` só deixa o commit passar se **aquele conteúdo exato** foi aprovado. Qualquer mudança depois da
  revisão exige uma revisão nova.
- O `pre-push` confere cada commit que vai subir, inclusive os feitos com `--no-verify`.

Os ganchos só conferem o registro, em menos de um segundo; não rodam a revisão. Quem tem acesso à máquina consegue
pular a trava, por isso ela protege contra esquecimento e contra agentes. Contra pessoas, a proteção vai ser uma
verificação obrigatória no servidor (próximo passo, quando houver equipe).

## O que cada utilitário verifica

| Utilitário | O que olha | O que procura |
|---|---|---|
| **Semgrep** | código-fonte, várias linguagens; regras `p/default` do registro | padrões de código inseguro: injeção (SQL, comando, caminho), XSS, desserialização insegura, criptografia fraca, uso perigoso de APIs e frameworks. Comentários `nosemgrep` não calam achado |
| **Trivy** | o projeto como sistema de arquivos | dependências com CVE conhecida (pom.xml, package-lock.json e outros manifestos), configuração arriscada de infraestrutura (Dockerfile, Compose, Kubernetes, Terraform) e segredos, inclusive em pastas de teste |
| **Bearer** | código-fonte (Java, JavaScript/TypeScript, Python, Go, Ruby, PHP) | dados sensíveis e pessoais indo para log, para terceiros ou para armazenamento sem proteção, e falhas de segurança do OWASP Top 10 |
| **TruffleHog** | os arquivos e o histórico do git ainda não publicado | segredos (chaves de API, tokens, senhas, chaves privadas), com centenas de detectores, sem testar a chave na internet. A saída bruta nunca é gravada |
| **Checkstyle** | código Java; regras derivadas do `google_checks.xml` da mesma versão | nomes, imports (sem `*`), chaves em `if`/`for`, linhas de até 120 caracteres, ordem e formatação de declarações. Indentação, ordem de imports e Javadoc obrigatório ficam de fora |
| **PMD** | código Java; regras `rulesets/java/quickstart.xml` | más práticas e erros comuns: comparação de strings com o literal no fim, variáveis e imports sem uso, blocos vazios, estruturas desnecessariamente complexas |
| **SpotBugs** | bytecode Java, compilado na hora com Maven sem rede | bugs prováveis: possível `NullPointerException`, recurso não fechado, exposição de estado interno, comparação errada, problemas de concorrência |

Cada achado entra numa categoria (segredo, segurança, configuração, dependência, má prática ou bug), e é a régua
abaixo que decide o veredito.

## Versões dos utilitários

Os utilitários só mudam quando você pede, como no `apt`:

```bash
recognitor versoes      # versão de cada utilitário na imagem e a última publicada (GitHub e PyPI); não muda nada
recognitor atualizar    # monta a imagem nova, mostra o que mudou e apaga a anterior
```

- **A imagem guardada:** `recognitor-utilitarios:atual` tem os 7 utilitários, as regras do Semgrep e as bases do
  Trivy do dia em que foi montada. `recognitor:atual` é uma camada fina por cima, com o jar do Recognitor.
- **A revisão** usa essa imagem e não monta nada; a primeira revisão numa máquina nova monta uma. Quando o próprio
  Recognitor muda, só a camada do jar é refeita, em segundos, sem tocar nos utilitários.
- **O `atualizar`** monta do zero (`--pull --no-cache`). Se falhar, a imagem anterior continua valendo. Ele também
  apaga as imagens que versões antigas do Recognitor montavam a cada revisão (`recognitor:<data>`).
- **Ficar numa versão:** regras novas podem barrar código que outra ferramenta da equipe (um SonarQube, por exemplo)
  ainda aceita. Enquanto você não rodar `atualizar`, as revisões continuam com as mesmas versões e as mesmas regras.

As versões usadas saem na linha `Utilitários:` do resumo, junto com a data da imagem, e no cabeçalho do relatório.

## O que reprova (a régua)

| Achado | Reprova quando |
|---|---|
| Segredo (TruffleHog, Trivy) | **sempre**, mesmo antigo, mesmo no histórico ainda não publicado. Só não reprova se o dono listar como falso positivo |
| Segurança e configuração (Semgrep, Bearer, Trivy) | achado novo a partir da gravidade escolhida (padrão: alta) |
| Dependência (Trivy) | crítica, mesmo antiga; e achado novo a partir da gravidade escolhida, se houver |
| Má prática (Checkstyle, PMD) | **sempre: qualquer violação nova**, que vai para "Refatorar agora" |
| Bug provável (SpotBugs) | achado novo a partir da gravidade escolhida (padrão: alta, a prioridade 1) |

**A gravidade que reprova é uma escolha de cada projeto**, no `recognitor.yml`: `reprova_a_partir_de: baixa` barra
todos os avisos (para quem resolve tudo); sem a linha, só alta e crítica barram (o que muitos clientes pedem). A
escolha sai no relatório e no resumo de cada revisão. Má prática e segredo reprovam sempre, qualquer que seja ela.

Se um utilitário não rodou, o veredito fica **incompleto**, e não aprovado.

## `recognitor.yml` (opcional, na raiz do projeto)

```yaml
reprova_a_partir_de: baixa                               # critica, alta (padrão), media, baixa, info
checkstyle: { modo: reprovar, regras: recognitor }       # so_relatorio só por pedido do dono
pmd: { modo: reprovar, regras: rulesets/java/quickstart.xml }
semgrep: { reprova_a_partir_de: alta, regras: p/default }  # por utilitário: passa na frente da geral
ignorar: [node_modules, target, build, dist, .git]   # nome de pasta (vale em qualquer lugar) ou caminho relativo à raiz
falsos_positivos:
  - { arquivo: src/test/resources/chave-exemplo.pem, hash: "<sha256 do relatorio.json>", motivo: "chave de teste" }
excecoes:          # achados de segurança, configuração ou bug aceitos pelo dono
  - { arquivo: src/main/java/X.java, regra: <id da regra>, motivo: "por que é aceito" }
```

Segredos e dependências críticas não podem ser afrouxados: o arquivo é recusado se tentar. O falso positivo vale para
um arquivo exato e um valor exato (o hash), nunca para um curinga.

A exceção vale para um arquivo e uma regra exatos, com motivo obrigatório, e só para segurança, configuração, bug e
dependência (por exemplo, uma CVE sem versão corrigida publicada; diga no motivo quando ela sai): má prática se
refatora, e dependência crítica reprova mesmo listada. O Semgrep roda com `--disable-nosem`, então comentário `nosemgrep` no código não cala achado; o
lugar de aceitar um achado é o `recognitor.yml`, à vista no diff. `--respeitar-supressoes` (ou a caixa no painel) muda
isso numa revisão, para quem segue os padrões de uma contratante, e fica marcado no relatório.

## Corrigir, publicar e o painel

```bash
recognitor corrigir <caminho> [--agente local|openai|gemini|anthropic|claude|codex|agy]   # padrão: IA local
recognitor propostas <caminho> [--aprovar N | --recusar N]       # arquivos novos que a correção propôs
recognitor corrigir <caminho> --agente claude --incluir-antigos   # também a dívida da linha de base, em lotes
recognitor linha-de-base <caminho> --encolher                     # tira da dívida o que já foi corrigido
recognitor publicar <caminho> --mensagem "<texto>" [--modo commit|push|pr]   # padrão: só commit
recognitor situacao <caminho> [--json]                            # o que já foi feito
recognitor projetos [--json]                                      # os projetos já revisados e a última revisão
recognitor painel <caminho>                                       # página local com tudo isso
```

- **Corrigir:** o agente recebe o último relatório e as regras (sem commit, sem mexer no `recognitor.yml`, sem
  comentários de supressão). Vão **todos os achados novos**: primeiro os que reprovam, depois os avisos, que também se
  corrigem, mesmo num projeto aprovado, porque boa prática se aplica sempre. Ficam de fora só as exceções que o dono
  aceitou no `recognitor.yml`. Se ele fizer commit ou mexer na configuração, a correção é recusada. Quem gerou o código
  pode corrigir, mas quem valida é sempre uma nova revisão.
- **Quem corrige:** `local` (padrão, o InferSSD), `openai`, `gemini` e `anthropic` usam o **agente de correção do
  próprio Recognitor**: 5 ferramentas (`ler`, `trocar`, `testar`, `propor_arquivo`, `terminar`), instruções curtas,
  o mesmo protocolo (`/chat/completions`) para todos. `claude`, `codex` e `agy` são os CLIs, o plano B, restritos às
  ferramentas de editar. O agente próprio só existe dentro do `corrigir`.
- **Chaves de API** (só os agentes próprios fora o local): `RECOGNITOR_OPENAI_KEY`, `RECOGNITOR_GEMINI_KEY`,
  `RECOGNITOR_ANTHROPIC_KEY`, no ambiente ou em `~/.config/recognitor/chaves` (um `NOME=valor` por linha, permissão
  600; recusado se outros puderem ler). Quem preenche é o dono; a chave nunca vai para log, histórico, relatório ou
  saída. Modelo e endereço: `RECOGNITOR_<PROVEDOR>_MODELO` e `RECOGNITOR_<PROVEDOR>_URL` (OpenAI e Gemini exigem o
  modelo; a Anthropic usa `claude-sonnet-5-5`). Sem chave, a CLI diz qual variável falta e o painel desliga a opção.
  As chaves só são lidas quando o agente escolhido precisa delas: com o arquivo em permissão errada, a IA local segue
  funcionando e o painel mostra os outros como "chaves com permissão errada".
  Limites por lote: 80 passos e 400 mil tokens (`RECOGNITOR_CORRETOR_TOKENS`).
- **Testes do projeto:** a ferramenta `testar` só existe se o `recognitor.yml` tiver `testes: "<comando>"` (roda sem
  shell, e o programa precisa estar na lista de permitidos).
- **O que o agente não lê:** só arquivos rastreados pelo git; nunca segredos (`.env*`, chaves e certificados como
  `*.pem`, `*.key`, `*.p12`, `*.jks`, `id_rsa*`, `credentials*`, `.netrc`, `.npmrc`...), nem o que o `ignorar` exclui,
  nem binários: primeiro pela extensão (imagens, áudio, vídeo, compactados, executáveis, bytecode, fontes, documentos
  de escritório, bancos de dados, modelos; a lista está em `TiposDeArquivo`), depois pelo byte nulo nos primeiros
  8 KB, que pega o binário disfarçado. Um link vale pelo destino: link para `.env` é recusado. O `trocar` usa o final
  de linha que o arquivo já usa (CRLF ou LF).
- **Travas, para qualquer agente:** arquivo mudado fora do lote volta ao que era (fica em `fora_do_lote` no
  histórico); comentário de supressão novo (`nosemgrep`, `NOPMD`, `@SuppressWarnings`, `eslint-disable`...) desfaz o
  lote (as anotações valem também com o nome completo, como `@java.lang.SuppressWarnings`); depois do lote, uma revisão nova, e achado que reprova e não existia nos arquivos do lote desfaz o lote
  (`desfeito`). O histórico registra passos e tokens de entrada e saída.
- **Arquivos novos:** nenhuma correção cria arquivo calada. O agente próprio propõe (`propor_arquivo`); arquivo que um
  CLI criar sai da árvore e vira proposta igual, com as mesmas travas (caminho, segredo, ignorado, supressão, 200 KB);
  o que não passa é descartado e fica em `propostas_recusadas` no histórico, e um binário é guardado em base64, sem
  perder bytes. `recognitor propostas <caminho>` lista, `--aprovar N` cria e prepara,
  `--recusar N` descarta; o painel tem os mesmos botões, e a decisão vai para o histórico.
- **Suas edições:** a correção prepara só o que o lote mudou. Edições suas ainda não preparadas ficam como estão, e a
  CLI e o painel avisam no começo (a revisão lê só o que está preparado).
- **Sem o que corrigir:** se a revisão não deixou achados, o agente nem é chamado (código 4, "nada a corrigir"). Se o
  agente terminar sem mudar nada, a correção não conta como feita: o histórico registra `sem_mudancas` (código 3).
- **Incluir os antigos** (`--incluir-antigos`, ou a caixa "incluir achados antigos (dívida)" no painel): vão também
  os achados guardados na linha de base. Antes do agente, num projeto Maven, uma **passada mecânica** do OpenRewrite
  (com o Maven do próprio projeto, receitas e versões fixas em `PassadaMecanica`) põe as chaves que faltam, separa
  declarações e põe o literal primeiro nas comparações; depois vem uma revisão nova. O resto vai ao agente em **lotes**
  de arquivos inteiros (até 150 achados), com as mesmas travas; a saída mostra "lote 7 de 40". O progresso fica em
  `correcao-progresso.json` na pasta do relatório: rodar de novo retoma de onde parou. No fim, uma revisão nova. O
  agente não pode mudar contratos (rotas HTTP, campos JSON, tabelas, API entre módulos).
- **Encolher a linha de base:** `recognitor linha-de-base <caminho> --encolher` mantém só as impressões que ainda
  aparecem no último relatório. Nunca acrescenta.
- **IA local:** `RECOGNITOR_IA_LOCAL_URL` (padrão `http://172.17.0.1:8792/v1`) e `RECOGNITOR_IA_LOCAL_MODELO` (padrão:
  o primeiro modelo do servidor).
- **Publicar:** só com o conteúdo preparado aprovado. Push e PR exigem permissão de escrita no repositório (consultada
  pelo `gh`).
- **Painel:** servidor só em `127.0.0.1`, com token por sessão; uma ação por vez. A página fica em
  `~/.local/share/recognitor/<projeto>/painel.html`. Os mesmos passos estão em `scripts/*.sh`.
- **Histórico:** cada revisão, correção e publicação vai para `~/.local/share/recognitor/<projeto>/historico.jsonl`,
  venha de onde vier. É assim que uma IA sabe o que o dono já fez por fora (`recognitor situacao`).

## A linha de base

Num projeto antigo, a primeira revisão acha muita dívida. O jeito curto de aceitar a dívida como linha de base:

```bash
recognitor iniciar /caminho/do/projeto        # pergunta antes de gravar; --sim grava sem perguntar
```

Ele faz a primeira revisão e mostra quantos achados viram linha de base, por utilitário, e o que continua reprovando
(segredos e dependências críticas). Com a sua confirmação, grava `.recognitor/linha-de-base.json` e um
`recognitor.yml` de modelo, e oferece a trava (`--trava` instala sem perguntar; `--sim` não instala a trava). Não faz
commit: ele mostra os comandos para preparar, revisar e publicar. Uma revisão incompleta não vira linha de base.

À mão, o caminho é:

1. Leia o `relatorio.md`.
2. Copie a `linha-de-base-proposta.json` da pasta do relatório para `.recognitor/linha-de-base.json` no projeto.
3. Faça o commit, que também passa pelo Recognitor, já com a linha de base nova.

Daí em diante, só o que é novo reprova. Segredos e dependências críticas nunca entram na linha de base.

## Ligar num agente (MCP)

Só com o "sim" do dono. O servidor é stdio, com o comando `recognitor mcp`; cada agente tem o seu jeito de
configurar. No Claude Code:

```bash
claude mcp add recognitor -- recognitor mcp
```

As ferramentas são assíncronas:

- `recognitor.revisar` começa a revisão e devolve um id na hora;
- `recognitor.situacao` acompanha a revisão;
- `recognitor.relatorio` lê o relatório, com filtros;
- `recognitor.situacao_projeto` diz o que já foi feito no projeto.

A skill (`recognitor instalar-skill`, só com o "sim" do dono) cria `~/.claude/skills/recognitor` apontando para
`skill/` e ensina a IA a consultar a situação antes de pedir qualquer coisa.

Uma revisão por vez em todo o host.

## Testes

```bash
mvn test                     # unidade, sem Docker
mvn verify -Pdocker          # monta a imagem de verdade e roda de ponta a ponta (rede e alguns minutos)
```

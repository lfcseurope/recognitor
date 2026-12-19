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

A cada revisão, a imagem Docker é montada na hora, com a última versão de cada utilitário. A análise roda sem rede,
com o projeto só para leitura. O design completo está em [`docs/design.md`](docs/design.md).

## Instalar

Requisitos: Java 25, Maven 3.9 e Docker.

```bash
cd ~/Projetos/recognitor
mvn -q package -DskipTests
ln -s ~/Projetos/recognitor/bin/recognitor ~/.local/bin/recognitor
```

## Usar

```bash
git add -A                        # o Recognitor analisa exatamente o que está preparado
recognitor .                      # monta a imagem, analisa e mostra o resumo
recognitor . --reusar             # reaproveita a imagem de menos de 24 horas (o relatório avisa)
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

## O que reprova (a régua)

| Achado | Reprova quando |
|---|---|
| Segredo (TruffleHog, Trivy) | **sempre**, mesmo antigo, mesmo no histórico ainda não publicado. Só não reprova se o dono listar como falso positivo |
| Segurança e configuração (Semgrep, Bearer, Trivy) | achado novo de gravidade alta ou crítica |
| Dependência (Trivy) | crítica, mesmo antiga |
| Má prática (Checkstyle, PMD) | **qualquer violação nova**, que vai para "Refatorar agora" |
| Bug provável (SpotBugs) | achado novo de prioridade 1 |

Se um utilitário não rodou, o veredito fica **incompleto**, e não aprovado.

## `recognitor.yml` (opcional, na raiz do projeto)

```yaml
checkstyle: { modo: reprovar, regras: recognitor }       # so_relatorio só por pedido do dono
pmd: { modo: reprovar, regras: rulesets/java/quickstart.xml }
semgrep: { reprova_a_partir_de: alta, regras: p/default }
ignorar: [node_modules, target, build, dist, .git]
falsos_positivos:
  - { arquivo: src/test/resources/chave-exemplo.pem, hash: "<sha256 do relatorio.json>", motivo: "chave de teste" }
excecoes:          # achados de segurança, configuração ou bug aceitos pelo dono
  - { arquivo: src/main/java/X.java, regra: <id da regra>, motivo: "por que é aceito" }
```

Segredos e dependências críticas não podem ser afrouxados: o arquivo é recusado se tentar. O falso positivo vale para
um arquivo exato e um valor exato (o hash), nunca para um curinga.

A exceção vale para um arquivo e uma regra exatos, com motivo obrigatório, e só para segurança, configuração e bug: má
prática se refatora. O Semgrep roda com `--disable-nosem`, então comentário `nosemgrep` no código não cala achado; o
lugar de aceitar um achado é o `recognitor.yml`, à vista no diff. `--respeitar-supressoes` (ou a caixa no painel) muda
isso numa revisão, para quem segue os padrões de uma contratante, e fica marcado no relatório.

## Corrigir, publicar e o painel

```bash
recognitor corrigir <caminho> [--agente local|claude|codex|agy]   # padrão: IA local (Codex apontado para o InferSSD)
recognitor publicar <caminho> --mensagem "<texto>" [--modo commit|push|pr]   # padrão: só commit
recognitor situacao <caminho> [--json]                            # o que já foi feito
recognitor projetos [--json]                                      # os projetos já revisados e a última revisão
recognitor painel <caminho>                                       # página local com tudo isso
```

- **Corrigir:** o agente recebe o último relatório e as regras (sem commit, sem mexer no `recognitor.yml`, sem
  comentários de supressão). Se ele fizer commit ou mexer na configuração, a correção é recusada. Quem gerou o código
  pode corrigir, mas quem valida é sempre uma nova revisão.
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

## Ligar no Claude Code (MCP)

Só com o "sim" do dono:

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

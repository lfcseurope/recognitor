# Recognitor — design

Data: 2026-12-18. Pedido do dono. Codinome: **Recognitor** (o revisor de código).

## Intenção

O dono publica só versões estáveis, em commits grandes. **O Recognitor é a rotina de publicação: nenhum commit
acontece sem passar por ele antes** (decisão do dono, 18/12/2026). O código passa por um **code review de verdade**,
feito por ferramentas e não por opinião de modelo. A regra do dono, de 18/12/2026:

- **IA não faz o code review final.** O veredito vem de 7 utilitários:
  - Semgrep;
  - Trivy;
  - Bearer;
  - TruffleHog;
  - Checkstyle;
  - PMD;
  - FindBugs, hoje na forma do **SpotBugs**, que é o sucessor dele.
- **Quem escreveu o código não participa da verificação.** Quem executa é a IA local por padrão, ou o CLI se o dono especificar. Quem corrige é decidido pelo dono: a IA local é o padrão, a IA que implementou o código é o primeiro candidato para aplicar as correções, ou se o dono especificar pode ser um CLI diferente do que escreveu o código.
- **Os utilitários estão sempre atualizados.**

O Recognitor é um **app à parte, de uso geral**, e não uma peça do Tantum. Ele serve aos projetos de hoje (o Tantum e o
`pdf-para-dxf`) e aos que vierem. Quem o aciona:

- o **Tantum**, quando a IA local roda a verificação, por exemplo antes de um PR do @desenvolvedor;
- o **Claude Code**, sempre que o claude perceber a necessidade de publicação deve perguntar se executa a publicação (rodar o code review antes de publicar usando IA local é diretriz padrão para o claude code);
- qualquer outro CLI ou agente (Codex, Gemini).

Ele **não fica rodando o tempo todo**: o ambiente é montado na hora, usado e desmontado.

## Metas, não-metas e antimetas

**Metas**

- Um comando, `recognitor /caminho/do/projeto`, que:
  1. **monta a imagem Docker na hora**, com a última versão de cada utilitário, das regras do Semgrep e das bases de
     vulnerabilidade do Trivy;
  2. roda os 7 utilitários contra o projeto;
  3. converte os achados para um formato único: gravidade, regra, arquivo, linha e mensagem;
  4. aplica uma **régua fixa** e dá o veredito: **APROVADO**, **REPROVADO** ou **INCOMPLETO**;
  5. grava o relatório;
  6. **apaga o container e a imagem**.
- Um **servidor MCP** com a mesma função, para o Tantum, o Claude Code e outros agentes chamarem como ferramenta.
- O **mesmo resultado** pelas duas portas: o veredito não depende de quem aciona.
- Um relatório que serve a dois leitores:
  - `relatorio.md` para o dono;
  - `relatorio.json` para a IA que vai resumir ou corrigir.

**Não-metas**

- Corrigir código. O Recognitor só aponta; quem corrige é decidido pelo dono.
- Rodar testes de unidade e de integração. Eles são outra rotina, que o dono vai definir.
- 
- A trava no servidor (GitHub Actions rodando o Recognitor como verificação obrigatória do PR). Por enquanto a trava é
  local; quando o dono estiver numa equipe, esse é o próximo passo, e a imagem e o comando já servem para isso.
- Revisão por IA dentro do Recognitor. Uma IA pode **ler** o relatório e resumi-lo, mas não muda o veredito.

**Antimetas** (falhou, mesmo que funcione)

- Um veredito que muda conforme o modelo que leu o relatório.
- Utilitários velhos. Uma imagem antiga reaproveitada sem o dono pedir.
- Um relatório que **guarda segredos**. O TruffleHog acha a senha; o relatório diz onde ela está, nunca qual é.
- Uma revisão que **altera o projeto** analisado.
- Uma revisão que **nunca aprova**, porque os achados antigos do projeto bloqueiam para sempre (ver "Linha de base").

## Restrições

- **Roda no host do dono** (Linux, Docker 29). O notebook bate no limite térmico (ver nota de 17/12/2026), então é
  **uma revisão por vez** e nada em paralelo.
- **Rede só na montagem.** A construção da imagem baixa os utilitários, as regras do Semgrep e as bases do Trivy. A
  análise roda **sem rede** (`--network none`). Nenhum código sai da máquina, e as ferramentas que tentam baixar algo
  na hora da análise (as regras `p/...` do Semgrep e a base do Trivy) usam o que já veio na imagem.
- **Sem credenciais.** O container não recebe `~/.claude`, `~/.ssh`, `~/.config/gh`, `.env` de fora do projeto nem
  o socket do Docker.
- **O projeto é montado só para leitura.** Para compilar o Java (o SpotBugs precisa do bytecode), o runner trabalha
  numa **cópia** dentro do container.
- **Linguagens dos projetos atuais:** Java (Tantum: Ratio, Aptus, Ordo), TypeScript e JavaScript (tantum-web,
  tantum-app, extensão) e Python (`pdf-para-dxf`).
  - Semgrep, Trivy, Bearer e TruffleHog cobrem todas.
  - Checkstyle, PMD e SpotBugs só valem para Java. Sem Java no projeto, ficam como "não se aplica", e isso **não**
    deixa a revisão incompleta.

## Abordagens

1. **Imagem com os 7 utilitários e um runner dentro dela, mais um lançador no host (escolhida).**
   
   - O **runner** fica dentro da imagem. Ele roda os utilitários, normaliza os achados, aplica a régua e escreve o
     relatório. O código parte do que a oficina do Tantum já faz em `Revisao.java`: os comandos de cada utilitário e a
     leitura de cada relatório.
   - O **lançador** fica no host e é usado pelo comando e pelo servidor MCP. Ele monta a imagem, roda o container com
     as travas e devolve o veredito.
   
   Com isso, tudo que analisa fica dentro da caixa e é jogado fora no fim.

2. **Utilitários instalados no host**, como a oficina faz hoje. Descartada:
   
   - desatualiza;
   - roda com acesso a tudo do notebook;
   - não é portátil para outro projeto ou máquina.

3. **Um container por utilitário, com as imagens oficiais de cada um.** Isso é muito usado em CI, mas são 7 imagens
   com formatos e travas diferentes para manter, e o SpotBugs e o Checkstyle não têm imagem oficial. Descartada a favor
   de uma imagem só.

## Como o dono usa

**Pelo Claude Code ou pelo terminal**

```
recognitor /tantum/codigo            # revisa o projeto inteiro
recognitor /tantum/codigo --base master   # usa a linha de base do projeto e compara com master (ver abaixo)
```

A revisão leva alguns minutos, por causa da montagem da imagem. No fim, aparece um resumo:

```
Recognitor — /tantum/codigo — 2026-12-18 14:02
Utilitários: semgrep 1.x · trivy 0.7x · bearer 2.x · trufflehog 3.x · checkstyle 1x · pmd 7.x · spotbugs 4.x
Veredito: REPROVADO
  novos: 1 alta (semgrep java.lang.security.audit.sqli), 0 segredos
  antigos (linha de base): 214, sem mudança
Relatório: ~/.local/share/recognitor/tantum-codigo/2026-12-18-1402/relatorio.md
```

O código de saída é **0** para aprovado, **1** para reprovado, **2** para incompleto e **3** para erro do próprio
Recognitor.

**Pelo Tantum**

A oficina ganha uma ferramenta que chama o `recognitor` no host. A IA local:

1. aciona a revisão;
2. recebe o veredito e o `relatorio.json`;
3. resume para o dono no chat.

O dono decide quem corrige. **Exceção, por padrão:** reprovação por Checkstyle ou PMD vai **direto para
refatoração**, sem esperar decisão, feita por quem corrige (a IA local ou um CLI diferente do que escreveu o código).
O relatório separa essa parte numa seção "Refatorar agora". Essa integração é feita no Tantum, não neste projeto; aqui fica só a interface estável
(o comando, o servidor MCP e o formato do relatório).

**Por outros agentes**

O servidor MCP (`recognitor mcp`, em stdio) é **assíncrono**, porque uma revisão leva minutos e os clientes MCP
desistem bem antes:

- `recognitor.revisar`, com o caminho e as opções: começa a revisão e devolve na hora o identificador dela;
- `recognitor.situacao`, com o identificador: diz se está montando, analisando ou terminou e, no fim, o veredito e o
  caminho do relatório;
- `recognitor.relatorio`: lê os achados de uma revisão já feita, filtrando por gravidade ou utilitário.

**Uma revisão por vez, em todo o host** (uma trava em arquivo vale para o comando e para o servidor MCP). Um segundo
pedido é **recusado na hora**, com o identificador da revisão em andamento, em vez de ficar numa fila escondida.

**Quem pediu:** o comando e as ferramentas aceitam um campo opcional `solicitante` (ex.: "@reverso", "claude-code"),
que vai para o relatório. O Recognitor **não** confere se quem pediu é quem escreveu o código. Essa separação é
responsabilidade de quem aciona; o Recognitor é neutro e dá o mesmo veredito para qualquer um.

## O que é analisado

- **Exatamente o que vai ser commitado**: o conteúdo preparado no git (o *index*, o que `git add` separou). O lançador
  grava esse conteúdo como uma árvore (`git write-tree`) e extrai essa árvore para a cópia dentro do container.
  Arquivos não preparados e os ignorados pelo `.gitignore` ficam de fora.
- **O histórico que ainda não foi publicado.** O TruffleHog também roda em modo `git` sobre os commits que ainda não
  estão no remoto (`origin/<branch>..HEAD`, ou o histórico inteiro na primeira publicação). Um segredo apagado do
  código mas que ficou num commit ainda não publicado **reprova**, porque seria publicado junto.
- Com `--commit <ref>`, analisa um commit que já existe (usado na conferência antes do push).
- Projeto sem git: analisa a pasta como está, e o relatório avisa.

## A trava no git (nenhum commit sem o Recognitor)

- `recognitor instalar-trava /caminho/do/projeto` instala dois ganchos no repositório (`pre-commit` e `pre-push`).
- **Aprovação por conteúdo:** cada revisão APROVADA grava um registro com a impressão digital da árvore analisada (o
  hash da árvore do git) em `~/.local/share/recognitor/aprovacoes/`.
- **`pre-commit`:** calcula a árvore do que está preparado. Se existe aprovação para **essa** árvore, o commit passa.
  Se não existe, o commit é recusado com a instrução: "rode `recognitor` neste projeto". Qualquer mudança depois da
  revisão muda a árvore e exige nova revisão.
- **`pre-push`:** confere que cada commit que vai subir tem aprovação para a árvore dele. Pega commits feitos com
  `--no-verify` ou antes da trava existir.
- Os ganchos **não rodam a revisão**, que leva minutos; só conferem o registro, em menos de um segundo.
- Limite conhecido: quem tem acesso à máquina pode pular os ganchos (`--no-verify` nos dois) ou apagar os registros. A
  trava local protege contra esquecimento e contra agentes; contra pessoas, a proteção é a trava no servidor (fora do
  escopo por enquanto).

## A régua (o que reprova)

**Padrão, aprovado pelo dono em 18/12/2026.** Reprova quando aparece:

- **Segredo:** qualquer segredo encontrado pelo TruffleHog, pelo Trivy ou pelo Bearer, salvo os da lista de falsos
  positivos (abaixo).
- **Segurança no código:** achado novo de gravidade **crítica** ou **alta** dos utilitários de segurança: Semgrep,
  Bearer e a parte de configuração do Trivy.
- **Má prática (Checkstyle e PMD):** **qualquer** violação nova das regras em uso. Decisão do dono: má prática é
  impeditiva, porque o código vai ser mantido por pessoas numa equipe, inclusive o dono. As regras padrão do
  Recognitor miram má prática, e não gosto pessoal de formatação (ver "Decisões minhas").
- **Bug provável:** achado novo de prioridade 1 do SpotBugs (o FindBugs), de qualquer categoria.
- **Dependência:** vulnerabilidade **crítica** de dependência (Trivy), **mesmo que antiga**, porque se resolve
  atualizando a dependência. As altas vão para o relatório.

Checkstyle e PMD só deixam de reprovar se o dono pedir, projeto a projeto, no `recognitor.yml` (modo "só relatório").
Os demais achados (médios, baixos e informativos de segurança, prioridades 2 e 3 do SpotBugs) vão para o relatório.

**INCOMPLETO** quando um utilitário que se aplica ao projeto não rodou: deu erro, estourou o tempo, ou o Java não
compilou para o SpotBugs. INCOMPLETO **não é aprovado**.

**Ajuste por projeto:** um arquivo `recognitor.yml` na raiz do projeto pode:

- apertar ou afrouxar a gravidade que reprova, por utilitário. As regras de segredo e de dependência crítica não podem
  ser afrouxadas. Checkstyle e PMD só passam para "só relatório" por pedido do dono;
- escolher as regras (as do Semgrep, o arquivo do Checkstyle, os rulesets do PMD);
- listar pastas a ignorar (ex.: `node_modules`, `target`, código gerado).

Sem o arquivo, vale o padrão.

**Falsos positivos de segredo:** chave de exemplo, segredo de teste. O `recognitor.yml` pode listar cada um
**individualmente**, pela impressão digital: o arquivo e o hash do valor, nunca o valor em si. Cada item tem um
**motivo** escrito. Não há curinga por pasta nem por regra. Se o valor mudar, o hash muda e ele volta a reprovar. O
relatório lista os falsos positivos aceitos, para o dono ver.

## Linha de base (achados antigos)

Um projeto grande como o Tantum já tem centenas de achados antigos. Se eles reprovassem, a revisão nunca aprovaria, e
ninguém leria o relatório.

- Na **primeira revisão** de um projeto, o Recognitor grava uma **proposta de linha de base**: a lista dos achados que
  já existem, cada um com uma impressão digital (utilitário, regra, arquivo e trecho do código, que sobrevive a mudança
  de linha).
- O dono **aceita** a linha de base copiando o arquivo para `.recognitor/linha-de-base.json` no projeto e fazendo o
  commit. A partir daí, **só achado novo reprova**. Os antigos aparecem no relatório como "dívida", com a contagem
  (subiu, desceu, igual).
- **Segredo nunca entra na linha de base.** Um segredo antigo continua reprovando até sair do código.
- Para as dependências, a impressão digital é pacote, versão e identificador da vulnerabilidade (CVE).
- `--base master` é só um atalho para avisar no relatório quais achados novos estão em arquivos mudados desde o
  `master`. Quem decide o veredito é a linha de base.

## O relatório

Fica em `~/.local/share/recognitor/<projeto>/<AAAA-MM-DD-HHMM>/`, fora do projeto, para não sujar o repositório:

- `relatorio.md`:
  - veredito;
  - versões dos utilitários;
  - novos achados por gravidade, com o arquivo, a linha e a mensagem;
  - utilitários que não rodaram e por quê;
  - a dívida;
- `relatorio.json`: o mesmo conteúdo, em formato para máquina;
- `brutos/`: o relatório original de cada utilitário, **menos o do TruffleHog**, que contém os segredos. Dele fica só
  o achado normalizado, com o segredo mascarado;
- `linha-de-base-proposta.json`.

## Exceções fora de segredo (decisão do dono, 18/12/2026)

Algumas regras do Semgrep são só de sintaxe. Por exemplo, `command-injection-process-builder` acusa **qualquer**
comando que não esteja escrito literal no código, mesmo validado por lista fechada.

- **Onde fica:** o `recognitor.yml` aceita `excecoes:`, cada uma com `{arquivo, regra, motivo}` exatos. Não há curinga
  por pasta nem por regra, e o motivo é obrigatório. Vale para achados de segurança, configuração e bug.
  - Não vale para segredos, que têm a lista própria por hash.
  - Não vale para dependências críticas.
  - Não vale para má prática, que se refatora; Checkstyle e PMD só mudam para "só relatório", por projeto. *(Decisão
    minha.)*
- **Onde aparece:** o relatório lista as exceções aceitas, como faz com os falsos positivos.
- **Supressão no código:** o Semgrep roda com `--disable-nosem`, então um comentário `nosemgrep` **não** cala achado.
  Silenciar um achado só é possível pelo `recognitor.yml`, onde fica à vista no diff e é decidido pelo dono.
  - O painel tem a opção **"respeitar comentários de supressão"**, desligada por padrão, para quem precisa testar pelos
    padrões de uma empresa contratante.
  - Uma revisão feita nesse modo fica marcada no relatório, no histórico e na aprovação.

## Quem corrige (decisão do dono, 18/12/2026)

- Quem gerou o código **nunca valida** o próprio código, mas **pode ser candidato a aplicar as correções**.

- O candidato padrão é a **IA local**. O desenvolvedor **sempre escolhe** no fim, porque o token de uma IA pode ter
  acabado.

- Os candidatos são:
  
  | Candidato   | Como é acionado                                                                                                                                |
  | ----------- | ---------------------------------------------------------------------------------------------------------------------------------------------- |
  | IA local    | InferSSD por um executor de agente; o executor ainda será escolhido num teste rápido, com o Codex apontado para o InferSSD como primeira opção |
  | Claude Code | `claude -p`                                                                                                                                    |
  | Codex       | `codex exec`                                                                                                                                   |
  | agy         | `agy -p`                                                                                                                                       |

- **A tarefa de correção** é montada pelo Recognitor a partir do `relatorio.json`: os motivos e a seção "Refatorar
  agora". As regras para o agente são:
  
  - não fazer commit;
  - não mexer no `recognitor.yml` nem na linha de base;
  - não usar comentários de supressão.

- **Quando o agente termina:**
  
  - se ele fez commit ou mexeu na configuração do Recognitor, a correção é recusada e o painel avisa;
  - se não, a revisão roda de novo sozinha.

## O painel (pedido do dono, 18/12/2026)

Uma página HTML simples, **gerada para cada projeto** em `~/.local/share/recognitor/<projeto>/painel.html`. É nela
que o desenvolvedor decide o que fazer, por isso ela sempre oferece todas as opções.

- **Como funciona:** uma página estática não executa nada. Por isso, `recognitor painel <caminho>` gera a página e sobe
  um servidor local, só em `127.0.0.1`, que executa as rotinas. Cada sessão tem um **token aleatório** na URL, e o
  servidor confere o token e a origem de cada pedido, para nenhum outro site do navegador conseguir acionar as rotinas.

- **O que mostra:**
  
  - o estado do projeto: branch, conteúdo preparado, se esse conteúdo já foi aprovado e o último push;
  - o histórico de revisões, com veredito, motivos e link para o relatório;
  - as rotinas de teste. O conteúdo delas será definido pelo dono; por ora, o lugar fica reservado.

- **O que permite fazer:**
  
  - **Revisar**, com a opção "respeitar comentários de supressão", desligada por padrão.
  
  - **Corrigir com:** IA local (marcada por padrão), Claude Code, Codex ou agy. Só aparecem os que estão instalados.
  
  - **Publicar**, disponível só com o conteúdo preparado aprovado:
    
    - **só commit** (padrão);
    - commit e push;
    - commit, push e PR.
    
    As opções de push e PR só ficam disponíveis se o usuário tiver permissão de escrita no repositório, consultada
    pelo `gh`. A mensagem do commit é escrita na página.

- **Rotinas por script:** cada ação roda um script com parâmetros, guardado no repositório (`scripts/`). Assim dá para
  chamar a mesma rotina fora do painel.

## O histórico: como uma IA sabe o que já aconteceu

Toda ação fica registrada em `~/.local/share/recognitor/<projeto>/historico.jsonl`, venha do painel, do terminal ou do
MCP:

- **revisão:** árvore, veredito, modo, quem pediu;
- **correção:** agente, início, fim e resultado;
- **publicação:** commit, push e link do PR.

O git continua sendo a fonte da verdade (o commit existe? já foi para o remoto?), e o histórico explica o caminho.

- **`recognitor situacao <caminho>`**, também como ferramenta MCP `recognitor.situacao_projeto`, responde numa linha:
  - se o conteúdo preparado está aprovado;
  - a última revisão;
  - a última correção;
  - a última publicação;
  - se há commits ainda não publicados.
- **Regra da skill:** antes de pedir ao dono para revisar ou publicar, a IA consulta essa situação. Se já foi feito,
  ela não pede de novo.

## A skill

O Recognitor vira uma skill do Claude Code em `skill/SKILL.md`, no repositório, instalada com `recognitor
instalar-skill`, que cria um link em `~/.claude/skills/recognitor`. A skill diz:

- **quando usar:** antes de qualquer commit, e quando o dono pede para publicar;
- **como usar:**
  1. consultar `recognitor situacao`;
  2. rodar a revisão pela CLI ou pelo MCP;
  3. se reprovar, levar o relatório ao dono com os candidatos a corrigir;
- **o que nunca fazer:**
  - tratar revisão por IA como portão;
  - fazer commit sem aprovação;
  - calar achado com comentário no código.

## Decisões minhas (o dono pode mudar)

- **Nome do repositório:** `recognitor`, privado no GitHub do dono, em `/home/lewis/Projetos/recognitor`.

- **Linguagem:** Java, a mesma do Tantum. Assim o código de `Revisao.java` é reaproveitado, e o dono mantém uma
  linguagem só.

- **Imagem guardada, atualizada por comando** (mudou em 19/12/2026; antes era montada do zero a cada revisão). Montar
  a cada revisão enchia o disco com cache de build e trocava as regras sem o dono decidir, o que pode barrar código
  que outra ferramenta da equipe ainda aceita. `recognitor versoes` compara a imagem com as últimas versões
  publicadas; `recognitor atualizar` monta do zero (`--pull --no-cache`) e apaga a anterior. A camada do jar é refeita
  sozinha quando o Recognitor muda. `--reusar` ficou sem efeito.

- **Projetos Java:** o runner compila uma cópia com o Maven em modo offline, usando o cache `~/.m2` do dono montado só
  para leitura. Se faltar dependência no cache, o SpotBugs fica INCOMPLETO, com o motivo.

- **Limites:** 20 minutos por utilitário e 60 minutos para a revisão inteira.

- **Linha de base:** aceita pelo dono com um commit no projeto. Esse commit também passa pelo Recognitor, já com a
  linha de base nova.

- **Regras padrão de má prática:**
  
  - **PMD:** o conjunto `quickstart`, que é a seleção do próprio PMD para más práticas e erros comuns;
  - **Checkstyle:** uma configuração do Recognitor baseada no padrão do Google, sem as regras puramente cosméticas
    que brigam com o estilo dos projetos (indentação de 2 espaços, ordem de imports) e com linha de até 120
    caracteres.
  
  Cada projeto pode trocar as regras.

- **Saída:** fora do projeto, em `~/.local/share/recognitor/`.

- **Claude Code:** o servidor MCP é registrado na configuração do Claude Code só quando o dono autorizar. Até lá,
  basta o comando.

## O que fica para quem construir

- O Dockerfile:
  - a base (JDK + Maven, Node para o Semgrep e o Bearer, quando precisarem);
  - como buscar a última versão de cada utilitário;
  - como deixar dentro da imagem as regras do Semgrep e as bases do Trivy, para a análise rodar sem rede.
- O formato da impressão digital da linha de base.
- O esquema exato do `relatorio.json` e do `recognitor.yml`.
- Como o lançador descobre se o projeto tem Java e quais módulos compilar.

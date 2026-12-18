# Recognitor — design

Data: 2026-12-18. Pedido do dono. Codinome: **Recognitor** (o revisor de código).

## Intenção

O dono publica só versões estáveis, em commits grandes. Antes de cada grande publicação, o código passa por um
**code review de verdade**, feito por ferramentas e não por opinião de modelo. A regra do dono, de 18/12/2026:

- **IA não faz o code review final.** O veredito vem de 7 utilitários:
  - Semgrep;
  - Trivy;
  - Bearer;
  - TruffleHog;
  - Checkstyle;
  - PMD;
  - FindBugs, hoje na forma do **SpotBugs**, que é o sucessor dele.
- **Quem escreveu o código não participa da verificação.** Quem executa é a IA local, ou o CLI que o dono mandar. Quem
  corrige é decidido pelo dono: a IA local, ou um CLI diferente do que escreveu o código.
- **Os utilitários estão sempre atualizados.**

O Recognitor é um **app à parte, de uso geral**, e não uma peça do Tantum. Ele serve aos projetos de hoje (o Tantum e o
`pdf-para-dxf`) e aos que vierem. Quem o aciona:
- o **Tantum**, quando a IA local roda a verificação, por exemplo antes de um PR do @desenvolvedor;
- o **Claude Code**, quando o dono pede "roda o code review antes de publicar";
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
- Rodar sozinho, sem ninguém pedir, ou ficar residente como serviço.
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

O dono decide quem corrige. Essa integração é feita no Tantum, não neste projeto; aqui fica só a interface estável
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

- **O commit que vai ser publicado**, e não a pasta de trabalho. O lançador extrai o `HEAD` (`git archive`) para a cópia
  dentro do container. Arquivos não commitados e os ignorados pelo `.gitignore` ficam de fora.
- **O histórico que vai junto.** O TruffleHog também roda em modo `git` sobre os commits que ainda não estão no remoto
  (`origin/<branch>..HEAD`, ou o histórico inteiro na primeira publicação). Um segredo apagado do código mas que ficou
  num commit ainda não publicado **reprova**, porque seria publicado junto. Para sair, o commit precisa ser refeito.
- Projeto sem git: analisa a pasta como está, e o relatório avisa.

## A régua (o que reprova)

**Padrão, aprovado pelo dono em 18/12/2026.** Reprova quando aparece:

- **Segredo:** qualquer segredo encontrado pelo TruffleHog, pelo Trivy ou pelo Bearer, salvo os da lista de falsos
  positivos (abaixo).
- **Segurança no código:** achado novo de gravidade **crítica** ou **alta** dos utilitários de segurança: Semgrep,
  Bearer e a parte de configuração do Trivy.
- **Bug provável:** achado novo de prioridade 1 do SpotBugs (o FindBugs), da categoria de correção ou de segurança.
- **Dependência:** vulnerabilidade **crítica** de dependência (Trivy), **mesmo que antiga**, porque se resolve
  atualizando a dependência. As altas vão para o relatório.

Os achados de estilo e de qualidade (Checkstyle, PMD e as demais categorias do SpotBugs) **não reprovam no padrão**.
Eles vão para o relatório, contados como dívida. Um projeto pode endurecer isso no `recognitor.yml`.

**INCOMPLETO** quando um utilitário que se aplica ao projeto não rodou: deu erro, estourou o tempo, ou o Java não
compilou para o SpotBugs. INCOMPLETO **não é aprovado**.

**Ajuste por projeto:** um arquivo `recognitor.yml` na raiz do projeto pode:
- apertar ou afrouxar a gravidade que reprova, por utilitário. As regras de segredo e de dependência crítica não podem
  ser afrouxadas;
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

## Decisões minhas (o dono pode mudar)

- **Nome do repositório:** `recognitor`, privado no GitHub do dono, em `/home/lewis/Projetos/recognitor`.
- **Linguagem:** Java, a mesma do Tantum. Assim o código de `Revisao.java` é reaproveitado, e o dono mantém uma
  linguagem só.
- **Montagem sempre do zero** (`docker build --pull --no-cache`). Existe `--reusar`, mas só se o dono pedir: ele
  aproveita a imagem anterior se ela tiver menos de 24 horas, e o relatório marca isso.
- **Projetos Java:** o runner compila uma cópia com o Maven em modo offline, usando o cache `~/.m2` do dono montado só
  para leitura. Se faltar dependência no cache, o SpotBugs fica INCOMPLETO, com o motivo.
- **Limites:** 20 minutos por utilitário e 60 minutos para a revisão inteira.
- **Linha de base:** aceita pelo dono com um commit no projeto.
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

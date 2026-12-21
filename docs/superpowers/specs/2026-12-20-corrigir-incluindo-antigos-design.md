# Corrigir incluindo os achados antigos — design

Aprovado pelo dono em 20/12/2026.

## Intenção

Hoje o `corrigir` só entrega ao agente os achados **novos**; a dívida guardada na linha de base fica para sempre.
O dono quer zerar a dívida (primeiro no Tantum: ~9.900 achados antigos) e quer poder pedir isso a qualquer hora,
**pela linha de comando e pelo painel**, em qualquer projeto. Motivo: o código vai ser mantido por uma equipe.

## Objetivos

- `recognitor corrigir <caminho> --agente <a> --incluir-antigos` corrige novos **e** antigos.
- No painel, uma caixa "incluir achados antigos (dívida)" ao lado do botão Corrigir, com o mesmo efeito.
- Funciona com milhares de achados: em **lotes**, com andamento visível e **retomada** depois de uma interrupção.
- O que é mecânico sai por ferramenta determinística (OpenRewrite), não por IA.
- `recognitor linha-de-base <caminho> --encolher` tira da linha de base as impressões que já não aparecem.

## Não objetivos

- Não muda a régua: achado antigo continua não reprovando.
- O MCP não ganha o corrigir agora.
- Os testes do projeto não passam a rodar dentro do Recognitor (o agente mantém os testes passando; o dono roda os
  oficiais).

## Antiobjetivos (seria falha mesmo funcionando)

- O agente ou a passada mecânica mexer no `recognitor.yml` ou na linha de base.
- Calar achados com comentários de supressão.
- Mudar contratos: rotas HTTP, nomes de campos JSON, tabelas/colunas, API usada por outros módulos. Achado que exija
  isso fica, e o dono decide se vira exceção.
- A linha de base ganhar impressões novas sem o dono pedir (o `--encolher` só remove).

## Abordagens consideradas

1. **Só agente, em lotes** — simples, mas manda ~4.900 "falta chave" para a IA: caro, lento e com risco de erro bobo.
2. **Passada mecânica (OpenRewrite) + agente em lotes para o resto** — escolhida. Determinística e barata para ~80%
   da dívida do Tantum; o agente fica com o que pede julgamento.
3. **Formatador (google-java-format)** — não põe chaves nem separa declarações; resolve pouco do que mais aparece.

## Como funciona

1. **Relatório:** o `relatorio.json` passa a ter a lista `antigos` completa (mesmo formato de `novos`), além de
   `antigos_por_utilitario`.
2. **Passada mecânica** (só com `--incluir-antigos`, só se há achado Java e o projeto usa Maven):
   - roda no host, com o Maven do próprio projeto, `rewrite-maven-plugin:run` com receitas fixas no código
     (chaves obrigatórias, uma declaração por linha, literal primeiro na comparação, imports sem `*`; a lista exata é
     validada no Tantum) e versões fixas no código;
   - uma vez por raiz de reator: a partir do `pom.xml` mais próximo de cada arquivo com achado, sobe enquanto o pai
     declara aquela pasta em `<modules>`;
   - se o Maven falhar, registra no histórico e segue só com o agente;
   - prepara o que mudou e faz uma **revisão nova**; os lotes saem desse relatório (as linhas mudaram).
3. **Lotes:** os achados para corrigir (novos + antigos, menos exceções aceitas) agrupados por arquivo, em ordem de
   caminho; um lote junta arquivos inteiros até 150 achados (um arquivo maior vira um lote sozinho). Cada lote é uma
   chamada do agente, com prazo de 60 minutos, e as mesmas travas de hoje (sem commit, sem mexer na configuração).
   A tarefa pede para mexer só nos arquivos do lote, salvo quem usa algo renomeado, e proíbe mudar contratos.
4. **Andamento e retomada:** `correcao-progresso.json` na pasta do relatório guarda os lotes feitos. Rodar de novo
   com o mesmo relatório pula os lotes feitos. A saída mostra "lote 7 de 40".
5. **Fim:** uma revisão nova. O que sobrar aparece como achado; o dono roda de novo ou decide exceções.
6. **Encolher a linha de base:** `recognitor linha-de-base <caminho> --encolher` lê o último relatório e mantém só as
   impressões que ainda aparecem nele. Nunca acrescenta.

## Decisões do builder (minhas)

- Tamanho do lote 150 e receitas/versões do OpenRewrite fixas em código (mudam com um commit, como o resto).
- Se um lote falhar (agente com erro ou sem mudanças), registra e segue para o próximo; o lote não é marcado como
  feito, então a próxima rodada tenta de novo.
- Uma recusa das travas (commit ou configuração) para tudo na hora.

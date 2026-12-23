---
name: recognitor
description: Use antes de qualquer commit, push ou PR, e quando o dono pedir para revisar, corrigir ou publicar um projeto. O Recognitor é a rotina de publicação — code review por utilitários (Semgrep, Trivy, Bearer, TruffleHog, Checkstyle, PMD, SpotBugs) numa imagem Docker nova; nenhum commit sem ele.
---

# Recognitor — a rotina de publicação

O veredito é dos utilitários e de uma régua fixa, **nunca de uma IA**. Você (a IA) pode pedir a revisão, ler o
relatório e ser candidata a corrigir; não pode validar o próprio código nem substituir o Recognitor por uma revisão sua.

## 1. Antes de pedir qualquer coisa: veja o que já aconteceu

Revisões, correções e publicações podem ter sido feitas pelo dono por fora (painel, terminal). Consulte primeiro:

```bash
recognitor situacao <caminho>          # uma linha; --json para tudo
```

ou a ferramenta MCP `recognitor.situacao_projeto` (`{"caminho": "<caminho absoluto>"}`).
`recognitor projetos` lista os projetos já revisados. Projeto que nunca passou pelo Recognitor: o dono prepara com
`recognitor iniciar <caminho>` (a linha de base é decisão dele; não rode com `--sim` sem ele pedir).

- `conteúdo preparado aprovado` → não peça nova revisão; siga para a publicação, se for o caso.
- Última publicação já tem o commit/PR que você ia pedir → não peça de novo; informe o que já existe.
- `commits não publicados: N` → há commits locais; o push é decisão do dono.

## 2. Revisar

Prepare o conteúdo (`git add`) e rode:

```bash
recognitor <caminho>                    # usa a imagem guardada dos utilitários
```

ou a ferramenta MCP `recognitor.revisar` (devolve um id; acompanhe com `recognitor.situacao`).
Códigos: 0 APROVADO, 1 REPROVADO, 2 INCOMPLETO, 3 erro.

O Semgrep roda com `--disable-nosem`: comentário `nosemgrep` **não** cala achado. Só o modo
`--respeitar-supressoes` (escolha do dono, para padrões de uma contratante) os respeita, e fica marcado no relatório.

## 3. Reprovou: leve ao dono, com os candidatos

Mostre os motivos (seções "Motivos" e "Refatorar agora" do `relatorio.md`) e também os avisos de "Novos achados",
que se corrigem mesmo num projeto aprovado: o `corrigir` manda todos ao agente. Quem corrige, o dono escolhe — o
padrão é a IA local, mas o token de uma IA pode ter acabado:

| Candidato | Comando |
|---|---|
| IA local (padrão, agente do Recognitor) | `recognitor corrigir <caminho>` |
| OpenAI / Gemini / Anthropic (agente do Recognitor, chave de API do dono) | `recognitor corrigir <caminho> --agente openai` (ou `gemini`, `anthropic`) |
| Claude Code (CLI, plano B) | `recognitor corrigir <caminho> --agente claude` |
| Codex (CLI, plano B) | `recognitor corrigir <caminho> --agente codex` |
| agy (CLI, plano B) | `recognitor corrigir <caminho> --agente agy` |

Nenhuma correção cria arquivo calada: os arquivos novos viram propostas. Mostre ao dono
`recognitor propostas <caminho>`; quem aprova (`--aprovar N`) ou recusa (`--recusar N`) é ele. Nunca peça nem
escreva chave de API: quem preenche é o dono.

Para corrigir também a dívida (os achados antigos da linha de base), acrescente `--incluir-antigos`: roda uma passada
mecânica (OpenRewrite) e depois o agente em lotes, retomando de onde parou. Depois, `recognitor linha-de-base <caminho>
--encolher` tira da linha de base o que sumiu.

Quem gerou o código pode ser escolhido para corrigir, mas a validação é sempre uma nova revisão do Recognitor.
Se o dono autorizar você a refatorar direto, corrija e rode a revisão de novo.

## 4. Publicar

Só com o conteúdo preparado aprovado. Padrão: só commit.

```bash
recognitor publicar <caminho> --mensagem "<mensagem>"                 # só commit (padrão)
recognitor publicar <caminho> --mensagem "<mensagem>" --modo push     # só com permissão e pedido do dono
recognitor publicar <caminho> --mensagem "<mensagem>" --modo pr       # idem
```

O painel (`recognitor painel <caminho>`) oferece tudo isso ao dono numa página local.

## Nunca

- nunca faça commit sem aprovação do Recognitor (a trava do git recusa; não contorne com `--no-verify`);
- nunca trate uma revisão por IA (sua ou de outra) como portão;
- nunca cale achado com comentário no código (`nosemgrep`, `NOPMD`, `CHECKSTYLE:OFF`, `@SuppressWarnings`);
- nunca mexa no `recognitor.yml` nem na `.recognitor/` sem o dono pedir — exceções e falsos positivos são decisão dele;
- nunca faça push ou PR sem o dono pedir.

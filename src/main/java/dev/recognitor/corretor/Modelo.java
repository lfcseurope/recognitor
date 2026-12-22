package dev.recognitor.corretor;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.List;

/** Quem responde ao agente de correção: um modelo no formato de chat da OpenAI, com ferramentas. */
@FunctionalInterface
public interface Modelo {

    /**
     * Uma chamada de ferramenta pedida pelo modelo.
     *
     * @param id o id da chamada, para o resultado voltar ligado a ela
     * @param nome o nome da ferramenta
     * @param argumentos os argumentos em JSON, como o modelo mandou
     */
    record Chamada(String id, String nome, String argumentos) {
    }

    /**
     * A resposta do modelo.
     *
     * @param mensagem a mensagem do assistente, para entrar no histórico da conversa
     * @param chamadas as ferramentas pedidas (vazia se ele só respondeu texto)
     * @param tokensEntrada os tokens do prompt
     * @param tokensSaida os tokens gerados
     */
    record Resposta(ObjectNode mensagem, List<Chamada> chamadas, long tokensEntrada, long tokensSaida) {

        /** Cria a resposta com cópias das listas. */
        public Resposta {
            mensagem = mensagem.deepCopy();
            chamadas = List.copyOf(chamadas);
        }

        @Override
        public ObjectNode mensagem() {
            return mensagem.deepCopy();
        }
    }

    /**
     * Pede a próxima resposta.
     *
     * @param mensagens a conversa até aqui
     * @param ferramentas as definições das ferramentas
     * @return a resposta
     * @throws IOException se o modelo não respondeu
     */
    Resposta responder(ArrayNode mensagens, ArrayNode ferramentas) throws IOException;
}

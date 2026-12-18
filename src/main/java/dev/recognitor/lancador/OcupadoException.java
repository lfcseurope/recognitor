package dev.recognitor.lancador;

/** Já há uma revisão em andamento no host. */
public class OcupadoException extends Exception {

    private static final long serialVersionUID = 1L;

    /** Cria a exceção com a descrição da revisão em andamento. */
    public OcupadoException(String emAndamento) {
        super(emAndamento);
    }
}

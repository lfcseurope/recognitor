package dev.recognitor.nucleo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Os resultados da régua não mudam depois de prontos, nem por quem os criou nem por quem os lê. */
class ImutaveisTest {

    @Test
    void vereditoGuardaUmaCopiaDosMotivos() {
        List<String> motivos = new ArrayList<>(List.of("m"));
        Veredito v = new Veredito(Veredito.Estado.REPROVADO, motivos);
        motivos.add("outro");
        assertEquals(List.of("m"), v.motivos());
        assertThrows(UnsupportedOperationException.class, () -> v.motivos().add("x"));
    }

    @Test
    void separacaoGuardaCopiasDosAchados() {
        Achado a = new Achado(Utilitario.PMD, "r", "baixa", "ma_pratica", "A.java", 1, "m", "x", null);
        List<Achado> novos = new ArrayList<>(List.of(a));
        LinhaDeBase.Separacao s = new LinhaDeBase.Separacao(novos, new ArrayList<>());
        novos.clear();
        assertEquals(1, s.novos().size());
        assertThrows(UnsupportedOperationException.class, () -> s.antigos().add(a));
    }
}

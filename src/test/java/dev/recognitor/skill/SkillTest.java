package dev.recognitor.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A skill que leva a rotina do Recognitor às IAs. */
class SkillTest {

    @TempDir
    Path tmp;

    @Test
    void skillTemPassosProibicoes() throws IOException {
        String s = Files.readString(Path.of("skill", "SKILL.md"));
        assertTrue(s.startsWith("---\nname: recognitor\ndescription: "), "frontmatter com name e description");
        for (String trecho : new String[] {"recognitor situacao", "--disable-nosem", "nunca faça commit sem aprovação",
            "IA local", "recognitor.situacao_projeto", "o dono escolhe"}) {
            assertTrue(s.contains(trecho), "falta: " + trecho);
        }
    }

    @Test
    void instalarCriaLinkIdempotente() throws IOException {
        Path repo = Files.createDirectories(tmp.resolve("repo/skill"));
        Path skills = tmp.resolve("home/.claude/skills");
        Path link = Skill.instalar(repo.getParent(), skills);
        assertEquals(skills.resolve("recognitor"), link);
        assertTrue(Files.isSymbolicLink(link));
        assertEquals(repo, Files.readSymbolicLink(link));
        assertEquals(link, Skill.instalar(repo.getParent(), skills));
    }

    @Test
    void naoSobrescrevePastaDeOutraSkill() throws IOException {
        Path repo = Files.createDirectories(tmp.resolve("repo/skill"));
        Path skills = Files.createDirectories(tmp.resolve("skills/recognitor")).getParent();
        assertThrows(IllegalStateException.class, () -> Skill.instalar(repo.getParent(), skills));
    }
}

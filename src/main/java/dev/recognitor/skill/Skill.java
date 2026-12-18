package dev.recognitor.skill;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Instala a skill do Recognitor para o Claude Code: um link para a pasta skill/ do repositório. */
public final class Skill {

    private Skill() {
    }

    /**
     * Cria (ou confirma) o link skills/recognitor para repo/skill.
     *
     * @param repo a raiz do repositório do Recognitor
     * @param skills a pasta de skills (por padrão ~/.claude/skills)
     * @return o link
     */
    public static Path instalar(Path repo, Path skills) throws IOException {
        Path alvo = repo.resolve("skill").toAbsolutePath().normalize();
        Path link = skills.resolve("recognitor");
        if (Files.isSymbolicLink(link)) {
            if (Files.readSymbolicLink(link).equals(alvo)) {
                return link;
            }
            throw new IllegalStateException(link + " já aponta para " + Files.readSymbolicLink(link)
                    + "; apague o link antes");
        }
        if (Files.exists(link)) {
            throw new IllegalStateException(link + " já existe e não é um link do Recognitor; nada foi mudado");
        }
        Files.createDirectories(skills);
        return Files.createSymbolicLink(link, alvo);
    }
}

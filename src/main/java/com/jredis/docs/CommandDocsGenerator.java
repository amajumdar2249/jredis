package com.jredis.docs;

import com.jredis.commands.CommandRegistry;
import com.jredis.commands.CommandRegistry.CommandMeta;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Build-time documentation generator that parses {@link CommandRegistry} metadata
 * and produces {@code docs/COMMANDS.md}.
 */
public final class CommandDocsGenerator {

    private CommandDocsGenerator() {
    }

    public static String generateMarkdown(CommandRegistry registry) {
        Map<String, List<CommandMeta>> byCategory = new LinkedHashMap<>();
        for (CommandMeta meta : registry.getCommandMetadata().values()) {
            byCategory.computeIfAbsent(meta.category(), k -> new ArrayList<>()).add(meta);
        }

        StringBuilder sb = new StringBuilder();
        sb.append("# JRedis Supported Commands Reference\n\n");
        sb.append("> Auto-generated from `com.jredis.commands.CommandRegistry` metadata.\n");
        sb.append("> Total registered commands: **")
                .append(registry.getCommandMetadata().size())
                .append("**\n\n");

        for (Map.Entry<String, List<CommandMeta>> entry : byCategory.entrySet()) {
            sb.append("## ").append(entry.getKey()).append(" Commands\n\n");
            sb.append("| Command | Syntax | Type | Summary |\n");
            sb.append("| :--- | :--- | :--- | :--- |\n");
            for (CommandMeta meta : entry.getValue()) {
                String mode = meta.writeCommand() ? "Write" : "Read / Control";
                sb.append("| `").append(meta.name()).append("` | `")
                        .append(meta.syntax().replace("|", "\\|")).append("` | ")
                        .append(mode).append(" | ")
                        .append(meta.summary()).append(" |\n");
            }
            sb.append("\n");
        }

        return sb.toString();
    }

    public static void main(String[] args) throws IOException {
        Path output = args.length > 0 ? Path.of(args[0]) : Path.of("docs", "COMMANDS.md");
        Path parent = output.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        String markdown = generateMarkdown(new CommandRegistry());
        Files.writeString(output, markdown, StandardCharsets.UTF_8);
        System.out.println("[jredis] Generated " + output + " (" + new CommandRegistry().getCommandMetadata().size() + " commands)");
    }
}

package br.com.doc.ingest.cli;

import java.io.PrintStream;
import java.util.Arrays;
import java.util.Map;

/** Ponto de entrada da CLI de cadastro (sem front). Saída: 0 ok · 1 falha de execução · 2 uso incorreto. */
public final class ClienteCli {

    private final Map<String, Comando> comandos;
    private final PrintStream saida;
    private final PrintStream erro;

    public ClienteCli(Map<String, Comando> comandos, PrintStream saida, PrintStream erro) {
        this.comandos = comandos;
        this.saida = saida;
        this.erro = erro;
    }

    public static void main(String[] args) {
        System.exit(new ClienteCli(Composicao.comandos(System.getenv(), System.out, System.err), System.out,
                System.err).executar(args));
    }

    public int executar(String... args) {
        if (args.length == 0) {
            erro.println(uso());
            return 2;
        }
        String subcomando = args[0];
        if (subcomando.equals("ajuda")) {
            saida.println(uso());
            return 0;
        }
        if (!Argumentos.subcomandos().contains(subcomando)) {
            erro.println("Subcomando desconhecido: " + subcomando);
            erro.println(uso());
            return 2;
        }
        Argumentos argumentos;
        try {
            argumentos = Argumentos.interpretar(subcomando, Arrays.asList(args).subList(1, args.length));
        } catch (IllegalArgumentException e) {
            erro.println(e.getMessage());
            erro.println(uso());
            return 2;
        }
        Comando comando = comandos.get(subcomando);
        if (comando == null) {
            erro.println("Subcomando ainda não disponível: " + subcomando);
            return 1;
        }
        return comando.executar(argumentos);
    }

    static String uso() {
        var sb = new StringBuilder("Uso: cli <subcomando> [--opcao valor ...]\n");
        for (String s : Argumentos.subcomandos().stream().sorted().toList()) {
            sb.append("  ").append(s);
            Argumentos.obrigatorias(s).forEach(o -> sb.append(" --").append(o));
            sb.append('\n');
        }
        sb.append("  ajuda");
        return sb.toString();
    }
}

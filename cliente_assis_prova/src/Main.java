import java.io.*;
import java.nio.charset.StandardCharsets;
import javax.swing.*;

/**
 * Ponto de entrada do cliente de sincronização de arquivos.
 */
public class Main {

    public static void main(String[] args) throws Exception {
        // Cria telaLog no EDT e aguarda
        telaLog[] telaHolder = {null};
        SwingUtilities.invokeAndWait(() -> telaHolder[0] = new telaLog());
        telaLog tela = telaHolder[0];

        // Redireciona System.out / err para a telaLog
        redirectToLog(tela);

        // Bandeja do sistema — abre no EDT
        bandejaSistema bandeja = new bandejaSistema(tela);
        SwingUtilities.invokeLater(bandeja::abriBandeja);

        System.out.println("[BOOT] Iniciando cliente_assistente_prova...");

        ClienteSinc cliente = new ClienteSinc("");

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\n[BOOT] Encerrando cliente...");
            cliente.parar();
        }, "Shutdown-Hook"));

        cliente.iniciar(); // bloqueia indefinidamente
    }

    private static void redirectToLog(telaLog tela) {
        try {
            PrintStream ps = new PrintStream(new OutputStream() {
                @Override
                public void write(byte[] b, int off, int len) {
                    String chunk = new String(b, off, len, StandardCharsets.UTF_8);
                    SwingUtilities.invokeLater(() -> {
                        if (telaLog.textologs != null) {
                            telaLog.textologs.append(chunk);
                            telaLog.textologs.setCaretPosition(
                                    telaLog.textologs.getDocument().getLength());
                        }
                    });
                }

                @Override
                public void write(int b) {
                    write(new byte[]{(byte) b}, 0, 1);
                }
            }, true, "UTF-8");
            System.setOut(ps);
            System.setErr(ps);
        } catch (UnsupportedEncodingException ignored) {}
    }
}

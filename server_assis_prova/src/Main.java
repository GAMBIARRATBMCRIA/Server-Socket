
/**
 * Ponto de entrada do servidor de sincronização de arquivos.
 * O servidor é iniciado pelo botão na janela Controle.
 */
public class Main {

    public static void main(String[] args) {
        java.awt.EventQueue.invokeLater(() -> new Controle().setVisible(true));
    }
}


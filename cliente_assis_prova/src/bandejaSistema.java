import java.awt.*;
import java.awt.event.*;
import java.net.URL;
import javax.swing.*;

/**
 * Ícone na bandeja do sistema com 3 estados visuais:
 *   DESCONECTADO → sinc.png  (buscando servidor)
 *   CONECTADO    → sinc.png  (ocioso, monitorando)
 *   ENVIANDO     → sinc.gif  (animado, transferindo)
 */
public class bandejaSistema {

    public enum Estado { DESCONECTADO, CONECTADO, ENVIANDO }

    private static bandejaSistema instancia;

    private TrayIcon trayIcon = null;
    private Image imgIdle;
    private Image imgEnviando;
    private final telaLog telaLogInst;

    public static bandejaSistema getInstancia() { return instancia; }

    public bandejaSistema(telaLog telaLogInst) {
        this.telaLogInst = telaLogInst;
        instancia = this;
    }

    public void abriBandeja() {
        try {
            if (!SystemTray.isSupported()) {
                System.out.println("[BANDEJA] SystemTray não suportado neste sistema.");
                return;
            }

            // Toolkit preserva animação GIF; ImageIO só lê o primeiro frame
            URL urlPng = getClass().getResource("/img/sinc.png");
            URL urlGif = getClass().getResource("/img/sinc.gif");
            imgIdle     = urlPng != null ? Toolkit.getDefaultToolkit().createImage(urlPng) : null;
            imgEnviando = urlGif != null ? Toolkit.getDefaultToolkit().createImage(urlGif) : imgIdle;

            if (imgIdle == null) {
                System.err.println("[BANDEJA] sinc.png não encontrado em /img/");
                return;
            }

            SystemTray tray = SystemTray.getSystemTray();
            PopupMenu popupMenu = new PopupMenu();

            MenuItem itemLog  = new MenuItem("Log de saída");
            MenuItem itemSair = new MenuItem("Sair");

            itemLog.addActionListener(e -> {
                if (telaLogInst != null) {
                    telaLogInst.setVisible(true);
                    telaLogInst.toFront();
                }
            });
            itemSair.addActionListener(e -> System.exit(0));

            popupMenu.add(itemLog);
            popupMenu.addSeparator();
            popupMenu.add(itemSair);

            trayIcon = new TrayIcon(imgIdle, "Sincronizador", popupMenu);
            trayIcon.setImageAutoSize(true);
            tray.add(trayIcon);

            // Ctrl+Shift + clique esquerdo abre o log
            trayIcon.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e)
                            && e.isControlDown() && e.isShiftDown()
                            && telaLogInst != null) {
                        telaLogInst.setVisible(true);
                        telaLogInst.toFront();
                    }
                }
            });

            setEstado(Estado.DESCONECTADO, null);

        } catch (Exception e) {
            System.err.println("[BANDEJA] Erro ao inicializar: " + e.getMessage());
            e.printStackTrace();
        }
    }

    public void setEstado(Estado estado) {
        setEstado(estado, null);
    }

    public void setEstado(Estado estado, String detalhe) {
        if (trayIcon == null) return;
        switch (estado) {
            case DESCONECTADO:
                trayIcon.setImage(imgIdle);
                trayIcon.setToolTip("Sincronizador — Buscando servidor...");
                break;
            case CONECTADO:
                trayIcon.setImage(imgIdle);
                trayIcon.setToolTip("Sincronizador — Conectado"
                        + (detalhe != null ? " · " + detalhe : ""));
                break;
            case ENVIANDO:
                trayIcon.setImage(imgEnviando);
                trayIcon.setToolTip("Sincronizador — Enviando"
                        + (detalhe != null ? " · " + detalhe : "..."));
                break;
        }
    }

    /** Compatibilidade com chamadas legadas que usam setStatus diretamente. */
    public void setStatus(String status) {
        if (trayIcon != null) trayIcon.setToolTip(status);
    }

    public TrayIcon getTrayIcon() { return trayIcon; }
}

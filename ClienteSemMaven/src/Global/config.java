package Global;

import java.awt.Image;
import java.io.*;
import java.util.*;
import javax.imageio.ImageIO;

public class config {

    public static int portaServidor = 12346;
    public static String enderecoSevidor = "ADM";
    public static String enderecoBroadcast = "10.130.79.255";

    // Versão do cliente — lida de config.txt
    public static String versao_cliente = "3";

    // Última configuração de rede com DHCP funcionando
    public static String ip_address    = "";
    public static String subnet_mask   = "";
    public static String gateway       = "";
    public static String nome_interface = "";

    static {
        carregarConfig();
    }

    // ─────────────────────────────────────────────────────────────────────
    // Persistência de config.txt
    // ─────────────────────────────────────────────────────────────────────

    private static File arquivoConfig() {
        return new File(System.getProperty("user.dir"), "config.txt");
    }

    /** Lê config.txt e preenche todos os campos estáticos. */
    private static void carregarConfig() {
        File f = arquivoConfig();
        if (!f.exists()) return;
        try (Scanner sc = new Scanner(f, "UTF-8")) {
            while (sc.hasNextLine()) {
                String linha = sc.nextLine().trim();
                if (linha.isEmpty() || !linha.contains("=")) continue;
                int idx = linha.indexOf('=');
                String chave = linha.substring(0, idx).trim();
                String valor = linha.substring(idx + 1).trim();
                switch (chave) {
                    case "IP_ADDRESS":  ip_address    = valor; break;
                    case "SUBNET_MASK": subnet_mask   = valor; break;
                    case "GATEWAY":     gateway       = valor; break;
                    case "INTERFACE":   nome_interface = valor; break;
                }
            }
        } catch (Exception e) {
            System.out.println("[config] Erro ao ler config.txt: " + e.getMessage());
        }
    }

    /** Persiste todos os campos em config.txt (sobrescreve). */
    public static void salvarConfig() {
        try (PrintWriter pw = new PrintWriter(new OutputStreamWriter(
                new FileOutputStream(arquivoConfig()), "UTF-8"))) {
            pw.println("VERSAO="    + versao_cliente);
            pw.println("IP_ADDRESS="  + ip_address);
            pw.println("SUBNET_MASK=" + subnet_mask);
            pw.println("GATEWAY="     + gateway);
            pw.println("INTERFACE="   + nome_interface);
        } catch (Exception e) {
            System.out.println("[config] Erro ao salvar config.txt: " + e.getMessage());
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Verificação e fallback de rede
    // ─────────────────────────────────────────────────────────────────────

    public static void verificarEAplicarRede() {
        try {
            String[] info = obterInfoIpconfig(); // [ip, mask, gateway, nomeInterface]
            String ipAtual    = info[0];
            String mascaraAtual = info[1];
            String gwAtual    = info[2];
            String ifaceAtual = info[3];

            boolean dhcpOk = ipAtual != null && !ipAtual.isEmpty() && !ipAtual.startsWith("169.254.");

            if (dhcpOk) {
                // IP válido — atualiza config.txt se mudou
                boolean mudou = !ipAtual.equals(ip_address)
                             || !mascaraAtual.equals(subnet_mask)
                             || !gwAtual.equals(gateway);
                ip_address    = ipAtual;
                subnet_mask   = mascaraAtual.isEmpty() ? subnet_mask : mascaraAtual;
                gateway       = gwAtual.isEmpty()      ? gateway      : gwAtual;
                nome_interface = ifaceAtual.isEmpty()  ? nome_interface : ifaceAtual;
                if (mudou) {
                    System.out.println("[Rede] IP válido: " + ip_address
                            + " | Máscara: " + subnet_mask
                            + " | Gateway: " + gateway
                            + " | Interface: " + nome_interface);
                    salvarConfig();
                }
            } else {
                System.out.println("[Rede] DHCP falhou ou IP APIPA detectado: '"
                        + ipAtual + "'");
                if (!ip_address.isEmpty() && !subnet_mask.isEmpty() && !nome_interface.isEmpty()) {
                    System.out.println("[Rede] Aplicando IP estático salvo: "
                            + ip_address + " / " + subnet_mask
                            + " via '" + nome_interface + "'");
                    aplicarIPEstatico(nome_interface, ip_address, subnet_mask, gateway);
                    Thread.sleep(3000); // aguarda interface subir
                } else {
                    System.out.println("[Rede] Sem configuração salva para fallback de IP.");
                }
            }
        } catch (Exception e) {
            System.out.println("[Rede] Erro ao verificar rede: " + e.getMessage());
        }
    }

    /**
     * Executa {@code netsh interface ip show config} e extrai IP, máscara, gateway
     * e nome da interface do primeiro adaptador com IP válido (não-APIPA).
     * Retorna array [ip, mask, gateway, nomeInterface]; campos podem ser "".
     */
    private static String[] obterInfoIpconfig() {
        String[] resultado = {"", "", "", ""};
        try {
            // netsh mostra nomes de interface exatamente como usados em "set address"
            Process proc = new ProcessBuilder(
                    "cmd.exe", "/c", "netsh interface ip show config")
                    .redirectErrorStream(true)
                    .start();
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), "UTF-8"));

            String linha;
            String ifaceAtual = "";
            String ipAtual    = "";
            String mascaraAtual = "";
            String gwAtual    = "";

            while ((linha = br.readLine()) != null) {
                // Nome da interface: linha contém aspas duplas ex: Configuração do adaptador "Ethernet":
                if (linha.contains("\"")) {
                    // Salva resultado do adaptador anterior se tinha IP válido
                    if (!ipAtual.isEmpty() && !ipAtual.startsWith("169.254.")) {
                        resultado[0] = ipAtual;
                        resultado[1] = mascaraAtual;
                        resultado[2] = gwAtual;
                        resultado[3] = ifaceAtual;
                        return resultado;
                    }
                    int ini = linha.indexOf('"') + 1;
                    int fim = linha.lastIndexOf('"');
                    ifaceAtual = (fim > ini) ? linha.substring(ini, fim).trim() : "";
                    ipAtual = mascaraAtual = gwAtual = "";
                }

                String linhaNorm = linha.trim();

                // IP: procura "Endereço IP" ou "IP Address"
                if ((linhaNorm.startsWith("Endere") || linhaNorm.startsWith("IP A"))
                        && linhaNorm.contains(":")) {
                    ipAtual = extrairAposDoisPontos(linhaNorm)
                                .replace("(Preferencial)", "").trim();
                }
                // Máscara: "Máscara" ou "Subnet"
                if ((linhaNorm.startsWith("M") && linhaNorm.contains("scara"))
                        && linhaNorm.contains(":")) {
                    mascaraAtual = extrairAposDoisPontos(linhaNorm);
                }
                // Gateway: "Gateway"
                if (linhaNorm.startsWith("Gateway") && linhaNorm.contains(":")) {
                    gwAtual = extrairAposDoisPontos(linhaNorm);
                }
            }
            br.close();

            // Checa último adaptador
            if (!ipAtual.isEmpty() && !ipAtual.startsWith("169.254.")) {
                resultado[0] = ipAtual;
                resultado[1] = mascaraAtual;
                resultado[2] = gwAtual;
                resultado[3] = ifaceAtual;
            }
        } catch (Exception e) {
            System.out.println("[Rede] Erro ao executar netsh: " + e.getMessage());
        }
        return resultado;
    }

    private static String extrairAposDoisPontos(String linha) {
        int idx = linha.lastIndexOf(':');
        return idx >= 0 ? linha.substring(idx + 1).trim() : "";
    }

    /**
     * Aplica configuração IP estática via netsh (requer privilégio de administrador).
     * Comando: {@code netsh interface ip set address "IFACE" static IP MASK GW 1}
     */
    private static void aplicarIPEstatico(String iface, String ip, String mask, String gw) {
        try {
            String cmd = "netsh interface ip set address \"" + iface + "\" static "
                       + ip + " " + mask
                       + (gw != null && !gw.isEmpty() ? " " + gw + " 1" : "");
            System.out.println("[Rede] Executando: " + cmd);
            ProcessBuilder pb = new ProcessBuilder("cmd.exe", "/c", cmd);
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            // Drena a saída para não bloquear
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), "UTF-8"));
            String linha;
            while ((linha = br.readLine()) != null) {
                System.out.println("[netsh] " + linha);
            }
            proc.waitFor();
        } catch (Exception e) {
            System.out.println("[Rede] Erro ao aplicar IP estático: " + e.getMessage());
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Utilitários de imagem (inalterados)
    // ─────────────────────────────────────────────────────────────────────

    public static String paramentroMensagem = "msg::";
    public static String paramentroComandoCmd = "comd::";
    public static String paramentroConfirmacaoDoClienteSim = "cfS::";
    public static String paramentroVerfificacao = "vfc::";

    public static String caminhoImagemIcon = "telaBloqueio.png";
    public static String caminhoImagemIconMenu = "imgIConBarra20v20.png";

    public static Image getImageIconMenu() {
        try {
            InputStream inputStream = config.class.getResourceAsStream("/imagens/" + caminhoImagemIconMenu);
            if (inputStream != null) return ImageIO.read(inputStream);
        } catch (Exception e) { e.printStackTrace(); }
        return null;
    }

    public static Image getIconImage() {
        try {
            InputStream inputStream = config.class.getResourceAsStream("/imagens/" + caminhoImagemIcon);
            if (inputStream != null) return ImageIO.read(inputStream);
        } catch (Exception e) { e.printStackTrace(); }
        return null;
    }
}

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lê e resolve de forma 100% independente o arquivo base.txt em disco,
 * mapeando o endereço MAC de cada estação para a sua identificação física (Bancada/Posição).
 *
 * <p>Características de isolamento:
 * <ul>
 *   <li>Não compartilha instâncias de memória com o servidor de controle.</li>
 *   <li>Funciona mesmo se o servidor de controle estiver fechado, travado ou offline.</li>
 *   <li>Verifica a data de modificação ({@code lastModified}) do arquivo em disco e
 *       recarrega o mapeamento automaticamente se houver alterações pelo professor.</li>
 *   <li>Nomeia as pastas no formato limpo e legível: {@code "B03_PC01_10-1F-74-40-F6-59"}.</li>
 * </ul>
 */
public class MapeamentoBancadas {

    public static class InfoBancada {
        public final String mac;
        public final String bancada;
        public final String posicao;
        public final String setor;
        public final String tombo;

        public InfoBancada(String mac, String bancada, String posicao, String setor, String tombo) {
            this.mac = normalizarMac(mac);
            this.bancada = bancada != null ? bancada.trim() : "";
            this.posicao = posicao != null ? posicao.trim() : "";
            this.setor = setor != null ? setor.trim() : "";
            this.tombo = tombo != null ? tombo.trim() : "";
        }

        /**
         * Retorna o nome formatado e sanitizado para a pasta no sistema de arquivos.
         * Formato: "B03_PC01 (10-1F-74-40-F6-59)".
         */
        public String getNomePasta() {
            if (!bancada.isEmpty() && !posicao.isEmpty()) {
                String nome = bancada + "_" + posicao + "_" + mac;
                return sanitizarNomeDiretorio(nome);
            } else if (!bancada.isEmpty()) {
                return sanitizarNomeDiretorio(bancada + "_" + mac);
            }
            return mac;
        }

        private String sanitizarNomeDiretorio(String nome) {
            // Remove caracteres inválidos no Windows: \ / : * ? " < > |
            return nome.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        }
    }

    private static final ConcurrentHashMap<String, InfoBancada> mapa = new ConcurrentHashMap<>();
    private static volatile long ultimaModificacao = -1;
    private static final Object lock = new Object();

    public static String normalizarMac(String mac) {
        if (mac == null) return ""; 
        return mac.trim().replace(':', '-').toUpperCase();
    }

    /**
     * Retorna o nome da subpasta correspondente ao MAC informado.
     * Exemplo: "B03_PC01 (10-1F-74-40-F6-59)".
     * Se o MAC não estiver cadastrado no base.txt, retorna o próprio MAC como fallback.
     *
     * @param mac endereço MAC da estação
     * @return nome da pasta no disco
     */
    public static String obterNomePasta(String mac) {
        if (mac == null || mac.trim().isEmpty()) {
            return "DESCONHECIDO";
        }
        verificarRecarga();
        String macNorm = normalizarMac(mac);
        InfoBancada info = mapa.get(macNorm);
            
        
        if (info != null) {
            return info.getNomePasta();
        }
        System.out.println("[BASE] MAC nao mapeado: '" + macNorm
                + "' | mapa tem " + mapa.size() + " entradas"
                + (mapa.isEmpty() ? " — verifique o caminho de base.txt" : ""));
        return macNorm;
    }

    /**
     * Retorna a informação completa de bancada cadastrada para o MAC, ou null se não cadastrado.
     */
    public static InfoBancada obterInfo(String mac) {
        if (mac == null) return null;
        verificarRecarga();
        return mapa.get(normalizarMac(mac));
    }

    /**
     * Força a releitura do arquivo base.txt a partir do disco.
     */
    public static void recarregar() {
        synchronized (lock) {
            carregar();
        }
    }

    private static void verificarRecarga() {
        File arquivo = obterArquivoBase();
        if (arquivo.exists()) {
            long mod = arquivo.lastModified();
            if (mod != ultimaModificacao) {
                synchronized (lock) {
                    if (mod != ultimaModificacao) {
                        carregar();
                    }
                }
            }
        }
    }

    private static File obterArquivoBase() {
        if (Config.CAMINHO_BASE_TXT != null && !Config.CAMINHO_BASE_TXT.trim().isEmpty()) {
            File f = new File(Config.CAMINHO_BASE_TXT);
            
            if (f.exists()) return f;
        }

        // Fallback 1: pasta Documents do usuário atual
        File f1 = new File(System.getProperty("user.home"), "Documents\\base.txt");
        if (f1.exists()) return f1;

        // Fallback 2: diretório atual de execução
        File f2 = new File("base.txt");
        if (f2.exists()) return f2;

        return new File(Config.CAMINHO_BASE_TXT);
    }

    private static void carregar() {
        File arquivo = obterArquivoBase();
        if (!arquivo.exists() || !arquivo.canRead()) {
            System.out.println("[BASE] Arquivo base.txt não encontrado em: " + arquivo.getAbsolutePath() + " (usando fallback por MAC)");
            return;
        }

        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(arquivo), "UTF-8"))) {
            mapa.clear();
            String linha;
            int total = 0;
            while ((linha = br.readLine()) != null) {
                linha = linha.trim();
                if (linha.isEmpty() || linha.startsWith("#") || linha.startsWith("--")) continue;

                // Formato padrão do ServerCliente: MAC|BANCADA|POSICAO|SETOR|TOMBO
                String[] partes = linha.split("\\|");
                if (partes.length < 3) continue;

                // Aceita apenas linhas cuja primeira coluna seja um MAC válido
                // (XX-XX-XX-XX-XX-XX ou XX:XX:XX:XX:XX:XX). Descarta linhas de controle
                // como "versao_alvo=5" ou "alvos_mac=|...|"
                String primeiraCol = partes[0].trim();
                if (!primeiraCol.matches("[0-9A-Fa-f]{2}[-:][0-9A-Fa-f]{2}[-:][0-9A-Fa-f]{2}[-:][0-9A-Fa-f]{2}[-:][0-9A-Fa-f]{2}[-:][0-9A-Fa-f]{2}")) {
                    continue;
                }

                if (partes.length >= 3) {
                    String mac = normalizarMac(partes[0]);
                    String bancada = partes[1].trim();
                    String posicao = partes[2].trim();
                    String setor = partes.length > 3 ? partes[3].trim() : "";
                    String tombo = partes.length > 4 ? partes[4].trim() : "";

                    InfoBancada info = new InfoBancada(mac, bancada, posicao, setor, tombo);
                    mapa.put(mac, info);
//                    System.out.println("guardando mac:"+mac+"inf "+info);
                    total++;
                }
            }
            ultimaModificacao = arquivo.lastModified();
            System.out.println("[BASE] " + total + " bancada(s) carregada(s) com sucesso de: " + arquivo.getAbsolutePath());
        } catch (Exception e) {
            System.err.println("[BASE] Erro ao carregar base.txt: " + e.getMessage());
        }
    }

    private MapeamentoBancadas() {}
}

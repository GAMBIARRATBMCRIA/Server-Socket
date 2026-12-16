package Servicos;

import BaseDados.ClientesConectados;
import BaseDados.infomacaoMaquinas;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Socket;
import java.util.ArrayList;

import javax.swing.JProgressBar;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

public class ComunicacaoClienteServer extends Thread {

    private BufferedReader in;
    private BufferedWriter enviarBuffer;
    private PrintWriter out;
    private Socket clienteSocket;

    private ClientesConectados infoCliente;
    public volatile String respostaClienteAtualizacao = null;

    public ComunicacaoClienteServer(Socket socketCliente) {
        try {
            clienteSocket = socketCliente;  

            in = new BufferedReader(new InputStreamReader(clienteSocket.getInputStream()));
            out = new PrintWriter(clienteSocket.getOutputStream(), true);
            enviarBuffer = new BufferedWriter(new OutputStreamWriter(clienteSocket.getOutputStream()));

            //para o vídeo
            
            start();
        } catch (Exception ex) {
            System.out.println("Erro no cliente Construtor Comunicação cliente:" + ex.getMessage());

            desconectarCliente(1);

            if (clienteSocket.isClosed()) {
                System.out.println("socket fechado");
            }

            this.interrupt();
            Thread.currentThread().interrupt();

            if (this.isInterrupted()) {
                System.out.println("interrompida");
            }
        }
    }

    @Override
    public void run() {
        try {
            // System.out.println("Cliente conectado: " + clienteSocket.getInetAddress().getHostAddress());
            ExecucaoAtividadesTela.publicarAvido("Cliente conectado: " + clienteSocket.getInetAddress().getHostAddress());

            if (!autenticarCliente()) {
                System.out.println("Cliente não encontrado!");
                ExecucaoAtividadesTela.publicarAvido("Cliente não cadatrado!");
            }

            if (this.infoCliente == null) {
                return;
            }

            this.infoCliente.setReceberComando(true);
            if (infoCliente.getTextoArea() == null) {
                infoCliente.setTextoArea(new JTextArea());
            }
            if (infoCliente.getBarraProgresso() == null) {
                infoCliente.setBarraProgresso(new JProgressBar(0, 100));
            }

            Instancias.getControlebaseIntancia().adicionarCliente(
                    infoCliente.getMacAddres(), this);
            Instancias.getCarregarTableInstacia().tabelaConectados();

            String linha;

            while ((linha = in.readLine()) != null) {

                if (linha.equalsIgnoreCase("ping")) {
                    enviarMensagemSimples("pong");
                    continue;
                }

                final JTextArea areaSaida = infoCliente.getTextoArea();
                final String textoLinha = linha + "\n";
                if (areaSaida != null) {
                    SwingUtilities.invokeLater(() -> {
                        areaSaida.append(textoLinha);
                        areaSaida.setCaretPosition(areaSaida.getDocument().getLength());
                    });
                }
//                System.out.println("recebido do cliente:" + linha);

                if (linha.startsWith("iniservice:")) {
                    carregarService(linha);
                }

                if (linha.startsWith("updaterequest:")) {
                    System.out.println("[Update] Cliente solicitou atualização: " + this.infoCliente.getMacAddres());
                    iniciarAtualizacaoAutomatica();
                }

                if (linha.contains("caminho de armazenenamento alterado para:") || linha.contains("Arquivo recebido com sucesso") || linha.contains("cancelar_envio_arquivo")) {
                    this.respostaClienteAtualizacao = linha;
                }

                Thread.sleep(100);
            }

        } catch (Exception ex) {
            System.out.println("Erro no cliente1:" + ex.getMessage());
            try {

                this.interrupt();
                Thread.currentThread().interrupt();

            } catch (Exception ex1) {
                ExecucaoAtividadesTela.publicarAvido("Erro (ComunicacaoClienteServer):" + ex1.getMessage());
            }
        } finally {
            desconectarCliente(1);
        }
    }

    public void enviarMensagemSimples(String mensagem) {
        out.println(mensagem);
        out.flush();
    }

    private Boolean autenticarCliente() {
        boolean validado = false;
        String versaoCliente = "0";
        try {

            String line = in.readLine();
            String dados[] = line.split(":");
            line = dados[0];
            if (dados.length > 1) {
                versaoCliente = dados[1];
            }

            System.out.println("linha recebida:" + line);

            if (line.contains("Erro:mac")) {
                validado = false;
            } else {

                if (verificaClienteBanco(line)) {
                    validado = true;
                    enviarMensagemSimples("autenticado");
                } else {
                    System.out.println("Validacao falhou:" + line);
                    validado = false;
                }
            }
        } catch (Exception ex) {
            ExecucaoAtividadesTela.publicarAvido("Erro na validação:" + ex.getMessage());
        }

        String versaoAlvo = Instancias.getControlebaseIntancia().getControleAtualizacao().versaoAlvo;
        String versaoReferencia = versaoAlvo.isEmpty() ? configs.configuracao.currentVersionClient : versaoAlvo;

        if (versaoCliente.equalsIgnoreCase(versaoReferencia)) {
            this.infoCliente.setStatusCliente("Ativo/Atualizado");
        } else {
            this.infoCliente.setStatusCliente("Ativo/Desatualizado");
            if (Instancias.getControlebaseIntancia().isMacElegivelParaAtualizacao(this.infoCliente.getMacAddres())) {
                System.out.println("Cliente elegível para atualização: " + this.infoCliente.getMacAddres());
                iniciarAtualizacaoAutomatica();
            } else {
                System.out.println("Cliente desatualizado, MAC não elegível para rollout: " + this.infoCliente.getMacAddres());
            }
        }

        return validado;

    }

    private String calcularHashArquivoServidor(String caminhoArquivo) throws Exception {
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        try (java.io.BufferedInputStream bis = new java.io.BufferedInputStream(new java.io.FileInputStream(caminhoArquivo))) {
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = bis.read(buffer)) != -1) {
                digest.update(buffer, 0, bytesRead);
            }
        }
        byte[] hashBytes = digest.digest();
        StringBuilder sb = new StringBuilder();
        for (byte b : hashBytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    public void iniciarAtualizacaoAutomatica() {
        new Thread(() -> {
            try {
                String caminhoPasta = Instancias.getControlebaseIntancia().getPastaAtualizacoes();
                File pastaAtualizacoes = new File(caminhoPasta);
                if (!pastaAtualizacoes.exists() || !pastaAtualizacoes.isDirectory()) {
                    System.out.println("Pasta de atualizacoes nao encontrada no Servidor: " + caminhoPasta);
                    return;
                }

                java.util.List<String[]> arquivos = new java.util.ArrayList<>();
                coletarArquivosRecursivos(pastaAtualizacoes, pastaAtualizacoes, arquivos);
                if (arquivos.isEmpty()) {
                    System.out.println("Nenhum arquivo na pasta de atualizacoes: " + caminhoPasta);
                    return;
                }

                this.respostaClienteAtualizacao = null;
                // "//att//" corresponde ao que o cliente verifica em ModuloSistema (startsWith("//att//"))
                enviarMensagemSimples("altcaminho://att//");

                int timeout = 0;
                while (this.respostaClienteAtualizacao == null && timeout < 100) { // 10s max
                    Thread.sleep(100);
                    timeout++;
                }

                if (this.respostaClienteAtualizacao == null || !this.respostaClienteAtualizacao.contains("caminho de armazenenamento alterado para:")) {
                    System.out.println("Falha ao preparar caminho no cliente.");
                    return;
                }

                for (String[] par : arquivos) {
                    String caminhoAbsoluto = par[0];
                    String caminhoRelativo = par[1]; // ex: "Cliente.exe" ou "lib\modulo.jar"
                    java.io.File file = new java.io.File(caminhoAbsoluto);

                    System.out.println("Enviando arquivo de atualizacao: " + caminhoRelativo);
                    String hash = calcularHashArquivoServidor(caminhoAbsoluto);

                    this.respostaClienteAtualizacao = null;
                    // caminhoRelativo preserva subdiretorios; o cliente chama mkdirs() antes de gravar
                    enviarMensagemSimples("tipodadoarquivo:" + caminhoRelativo);
                    Thread.sleep(200);
                    // ":size:<N>" permite o cliente ler exatamente N bytes sem depender de bytesRead < 1024
                    enviarMensagemSimples("hash:" + hash + ":size:" + file.length());
                    Thread.sleep(200);

                    enviarArquivo(caminhoAbsoluto);

                    timeout = 0;
                    while (this.respostaClienteAtualizacao == null && timeout < 600) { // 60s max
                        Thread.sleep(100);
                        timeout++;
                    }

                    if (this.respostaClienteAtualizacao == null || !this.respostaClienteAtualizacao.contains("Arquivo recebido com sucesso")) {
                        System.out.println("Falha no envio ou arquivo corrompido: " + caminhoRelativo);
                    }
                }

                System.out.println("Todos os arquivos enviados. Disparando atualizar...");
                enviarMensagemSimples("atualizar:");

            } catch (Exception e) {
                System.out.println("Erro na automacao de update: " + e.getMessage());
            }
        }).start();
    }

    /** Coleta recursivamente todos os arquivos de {@code dir}, armazenando pares
     *  {caminhoAbsoluto, caminhoRelativo} em {@code resultado}. O caminho relativo
     *  é calculado a partir de {@code raiz}, ex: "lib\modulo.jar". */
    private void coletarArquivosRecursivos(java.io.File dir, java.io.File raiz, java.util.List<String[]> resultado) {
        java.io.File[] conteudo = dir.listFiles();
        if (conteudo == null) return;
        for (java.io.File item : conteudo) {
            if (item.isDirectory()) {
                coletarArquivosRecursivos(item, raiz, resultado);
            } else if (item.isFile()) {
                String relativo = item.getAbsolutePath().substring(raiz.getAbsolutePath().length() + 1);
                resultado.add(new String[]{item.getAbsolutePath(), relativo});
            }
        }
    }

    public Boolean enviarMensagemPesada(String mensagem) {
        Boolean enviado = false;
        try {
            enviarBuffer.write(mensagem);
            enviarBuffer.newLine();
            enviarBuffer.flush();
            enviado = true;
        } catch (Exception ex) {
            enviado = false;
        }
        return enviado;
    }

    public Boolean fecharSocket() {
        try {
            clienteSocket.close();
            return true;
        } catch (Exception ex) {
            ExecucaoAtividadesTela.publicarAvido("Erro ao fechar socket:" + ex.getMessage());
            return false;
        }
    }

    public Boolean verificaClienteBanco(String mac) {
        Boolean achou = false;

        infomacaoMaquinas inf = Servicos.Instancias.getExecucaoAtividadesInstacia().procuraClientes(mac);

        // Reutiliza a instância existente para não perder textoArea, barraProgresso,
        // receberComando, statusCliente e painelVideo durante atualizações do banco.
        if (this.infoCliente == null) {
            this.infoCliente = new ClientesConectados();
        }

        if (inf != null) {
            System.out.println("Bancada:" + inf.getBancada());
            System.out.println("Posicao:" + inf.getPosicao());
            System.out.println("Setor:" + inf.getSetor());
            System.out.println("Mac:" + inf.getMacAddres());
            System.out.println("Tombo:" + inf.getTombo());

            infoCliente.setBancada(inf.getBancada());
            infoCliente.setClientesocket(this.clienteSocket);
            infoCliente.setEntrada(this.in);
            infoCliente.setSaidaBuffer(this.enviarBuffer);
            infoCliente.setSaidaPrint(this.out);
            infoCliente.setMacAddres(inf.getMacAddres());
            infoCliente.setPosicao(inf.getPosicao());
            infoCliente.setSetor(inf.getSetor());
            infoCliente.setTombo(inf.getTombo());
            infoCliente.setThreandCliente(this);

            infoCliente.setIpAddress(this.clienteSocket.getInetAddress().getHostAddress());
            achou = true;
        } else {
            if (!naoContemBaco(mac)) {
                System.out.println("Não foi inserido");
            }
            achou = false;
        }

        return achou;
    }

    private Boolean naoContemBaco(String mac) {
        if (this.infoCliente == null) {
            this.infoCliente = new ClientesConectados();
        }

        infoCliente.setBancada("====");
        infoCliente.setClientesocket(this.clienteSocket);
        infoCliente.setEntrada(this.in);
        infoCliente.setSaidaBuffer(this.enviarBuffer);
        infoCliente.setSaidaPrint(this.out);
        infoCliente.setMacAddres(mac);
        infoCliente.setPosicao("====");
        infoCliente.setSetor("====");
        infoCliente.setTombo("====");
        infoCliente.setThreandCliente(this);
        infoCliente.setIpAddress(this.clienteSocket.getInetAddress().getHostAddress());

        return true;
    }

    public ClientesConectados getonformacaoesCliente() {
        return infoCliente;
    }

    public void setInformacoesCliente(ClientesConectados atualizacoesCliente) {
        infoCliente = atualizacoesCliente;
    }

    public Boolean desconectarCliente(int codigo) {
        Boolean desconectador = false;
        //codigo 1 para indicar que vai ser fechado por um erro ao executar o cliente
        //diferente de 1 para idicar que foi o servidor que mandou encerrar
        boolean removido = false;
        if (codigo == 1) {
            while (clienteSocket != null && !clienteSocket.isClosed()) {
                System.out.println("Cliente closed:" + clienteSocket.isClosed());
                try {
                    out.flush();
                    out.close();
                    in.close();
                    clienteSocket.close();
                    desconectador = true;
                } catch (Exception ex) {
                    System.out.println("Erro (Comunicação cliente)" + ex.getMessage());
                    desconectador = false;
                    break; // evita loop infinito em caso de erro persistente
                }
            }

            // Remove da lista apenas se este handler ainda for o ativo para o MAC
            if (infoCliente != null && infoCliente.getMacAddres() != null) {
                removido = Instancias.getControlebaseIntancia().removerClienteSeIgual(infoCliente.getMacAddres(), this);

                if (removido) {
                    Instancias.getCarregarTableInstacia().removerClienteConexaoTable(infoCliente.getMacAddres());
                }
            } else {
                Instancias.getCarregarTableInstacia().tabelaConectados();
            }

        } else {
            while (clienteSocket != null && !clienteSocket.isClosed()) {
                System.out.println("Cliente closed:" + clienteSocket.isClosed());
                try {
                    out.flush();
                    out.close();
                    in.close();
                    clienteSocket.close();
                    desconectador = true;
                    removido = true;
                } catch (Exception ex) {
                    System.out.println("Erro (Comunicação cliente)" + ex.getMessage());
                    desconectador = false;
                    break;
                }
            }
            Instancias.getCarregarTableInstacia().tabelaConectados();
            this.interrupt();
        }

        return desconectador;
    }

    public void enviarArquivo(String caminho) {
        Thread enviarThread = new Thread(() -> {
            try {
                OutputStream outputStream = this.clienteSocket.getOutputStream();
                File fileToSend = new File(caminho);
                System.out.println("Enviando arquivo do caminho: " + caminho);

                FileInputStream fileInputStream = new FileInputStream(fileToSend);
                BufferedInputStream bufferedInputStream = new BufferedInputStream(fileInputStream);

                byte[] buffer = new byte[1024];
                int bytesRead;
                long fileSize = fileToSend.length();
                long totalBytesRead = 0;
                int progresso_atual = 0;

                infoCliente.getBarraProgresso().setVisible(true);
                infoCliente.getBarraProgresso().setValue(0);
                Boolean paraEnvio = false;
                //this.clienteSocket.setSoTimeout(100);
//                Thread tr = new Thread(){
//                   
//                };
//                tr.start();
                while ((bytesRead = bufferedInputStream.read(buffer)) != -1) {
                    outputStream.write(buffer, 0, bytesRead);
                    totalBytesRead += bytesRead;
                    System.out.println("Bytes enviados: " + bytesRead);

                    int progress = (int) ((totalBytesRead * 100) / fileSize);

                    if (progress > progresso_atual) {
                        infoCliente.getBarraProgresso().setValue(progress);
                        progresso_atual = progress;
                    }
                }

                bufferedInputStream.close();
//                if (bytesRead >= 1024) {
//                    //outputStream.write(0);
//                }

                outputStream.flush();

                System.out.println("Arquivo enviado com sucesso. Total de bytes enviados: " + totalBytesRead);

                infoCliente.getBarraProgresso().setVisible(false);

            } catch (Exception e) {
                ExecucaoAtividadesTela.publicarAvido(
                        "Erro ao enviar um arquivo para: " + this.infoCliente.getMacAddres()
                        + " BC: " + this.infoCliente.getBancada()
                        + " PO: " + this.infoCliente.getPosicao() + " | " + e.getMessage());
            }
        });

        enviarThread.start();
    }

    private String[] formatarService(String linha) {
        String[] texto = new String[3];

        String input = linha;

        int primeiroPipe = input.indexOf('|'); // Encontra o primeiro |
        int segundoPipe = input.indexOf('|', primeiroPipe + 1); // Encontra o segundo |

        if (primeiroPipe != -1 && segundoPipe != -1) { // Se encontrar ambos os |
            String parte1 = input.substring(0, primeiroPipe).trim(); // Extrai a primeira parte
            String parte2 = input.substring(primeiroPipe + 1, segundoPipe).trim(); // Extrai a segunda parte
            String parte3 = input.substring(segundoPipe + 1).trim(); // Extrai a terceira parte

            texto[0] = parte2;
            texto[1] = parte1;
            texto[2] = parte3;

        } else {
            System.out.println("Não foi possível separar o texto corretamente.");
        }
        return texto;
    }

    public void carregarService(String linha) {
        ArrayList<String[]> dados = new ArrayList<>();
        dados.add(formatarService(linha.replaceAll("iniservice:", "")));
        String line;

        try {
            // CORREÇÃO BUG 6: usar equalsIgnoreCase em vez de != (comparação de referência)
            while ((line = this.in.readLine()) != null && !line.equalsIgnoreCase("fimservice")) {

                if (line.equalsIgnoreCase("fimservice")) {
                    break;
                }
                if (line.contains("|") && !line.contains("---") && !line.contains("ServiceNameDisplayName")) {
//                    if (line.contains("iniservice:")) {
//                        System.out.println("linha serviço:"+line);
//                        line = line.replaceAll("iniservice:", "");
//                    }
                    dados.add(formatarService(line));
                }

            }

        } catch (IOException ex) {
            ExecucaoAtividadesTela.publicarAvido("Erro ao carregar os serviços!");
        }

        ExecucaoAtividadesTela.preencharServices(dados);
    }

}

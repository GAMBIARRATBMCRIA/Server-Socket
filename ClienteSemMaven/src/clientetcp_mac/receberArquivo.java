/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package clientetcp_mac;

import Global.InstanciasGlobais;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

import java.security.MessageDigest;


/**
 *
 * @author LAB01
 */
public class receberArquivo extends Thread {

    private ArmazenarInstacias instancias;
    private String hash = "";

    public receberArquivo(ArmazenarInstacias instancias) {
        this.instancias = instancias;
        start();
    }

    @Override
    public void run() {
        //controle executando comando
        InstanciasGlobais.setRecebendoArquivo(true);
        receberArquivo();
        this.interrupt();
        //controle executando comando
        InstanciasGlobais.setRecebendoArquivo(false);

    }

    private void receberArquivo() {
        System.out.println("Aguardando Hash...");
        File arquivo = new File(instancias.getCamnhoGravacao());
        BufferedOutputStream bufferedOutputStream = null;
        try {
            String linhaHash = instancias.getIn().readLine();
            if (linhaHash == null || !linhaHash.contains("hash:")) {
                instancias.getOut().println("cancelar_envio_arquivo");
                instancias.setTipodado("tipodadotexto");
                return;
            }

            // Formato: "hash:<sha256>:size:<bytes>" (novo) ou "hash:<sha256>" (legado)
            String semPrefixo = linhaHash.replaceFirst("hash:", "");
            String[] partes = semPrefixo.split(":size:");
            String hashEsperado = partes[0].trim();
            long fileSize = (partes.length > 1) ? Long.parseLong(partes[1].trim()) : -1L;

            System.out.println("Hash esperado: " + hashEsperado + " | Tamanho: " + fileSize + " bytes");

            // Garante que o diretório pai existe (ex: atualizacao\lib\)
            if (arquivo.getParentFile() != null) {
                arquivo.getParentFile().mkdirs();
            }

            InputStream inputStream = instancias.getSocket().getInputStream();
            instancias.getOut().println("Guardando em: " + instancias.getCamnhoGravacao());

            bufferedOutputStream = new BufferedOutputStream(new FileOutputStream(arquivo));
            byte[] buffer = new byte[4096];
            int bytesRead;
            long totalBytesRead = 0;

            if (fileSize > 0) {
                // Leitura exata: evita truncar no meio do stream TCP
                long restante = fileSize;
                while (restante > 0) {
                    int aLer = (int) Math.min(buffer.length, restante);
                    bytesRead = inputStream.read(buffer, 0, aLer);
                    if (bytesRead == -1) break;
                    bufferedOutputStream.write(buffer, 0, bytesRead);
                    totalBytesRead += bytesRead;
                    restante -= bytesRead;
                }
            } else {
                // Fallback legado: termina quando TCP entrega menos que o buffer
                while ((bytesRead = inputStream.read(buffer)) != -1) {
                    bufferedOutputStream.write(buffer, 0, bytesRead);
                    totalBytesRead += bytesRead;
                    if (bytesRead < buffer.length) break;
                }
            }

            bufferedOutputStream.flush();
            bufferedOutputStream.close();
            bufferedOutputStream = null;

            System.out.println("Recebido: " + totalBytesRead + " bytes. Validando SHA-256...");

            if (hashEsperado.equalsIgnoreCase(calcularHashArquivo(instancias.getCamnhoGravacao()))) {
                instancias.getOut().println("Arquivo recebido com sucesso");
            } else {
                arquivo.delete();
                instancias.getOut().println("cancelar_envio_arquivo");
                instancias.getOut().println("Arquivo corrompido — hash não confere");
            }
            instancias.setTipodado("tipodadotexto");

        } catch (Exception e) {
            System.out.println("Erro ao receber arquivo: " + e.getMessage());
            if (bufferedOutputStream != null) {
                try { bufferedOutputStream.close(); } catch (IOException ex) { /* ignorar */ }
            }
            if (arquivo.exists()) arquivo.delete();
            instancias.getOut().println("cancelar_envio_arquivo");
            instancias.getOut().println("Erro: " + e.getMessage());
            instancias.setTipodado("tipodadotexto");
        }
    }

    public String calcularHashArquivo(String caminhoArquivo) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (BufferedInputStream bis = new BufferedInputStream(new FileInputStream(caminhoArquivo))) {
            byte[] buffer = new byte[8192]; // Tamanho do buffer
            int bytesRead;
            while ((bytesRead = bis.read(buffer)) != -1) {
                digest.update(buffer, 0, bytesRead); // Atualiza o hash com os dados lidos
            }
        }
        // Converte os bytes do hash para uma string hexadecimal
        byte[] hashBytes = digest.digest();
        StringBuilder sb = new StringBuilder();
        for (byte b : hashBytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}

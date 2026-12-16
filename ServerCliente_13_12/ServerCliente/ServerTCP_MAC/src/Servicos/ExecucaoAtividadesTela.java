/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Servicos;

import BaseDados.ClientesConectados;
import Iniciar.PainelVideoIndividual;
import static Iniciar.QuadroVideos.tabPainelvideos;
import static Iniciar.painel.textAreaEnviar;
import configs.comandosServerCliente;
import java.awt.Color;
import java.awt.Component;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import javax.swing.GroupLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JFileChooser;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;

/**
 *
 * @author LAB01
 */
public class ExecucaoAtividadesTela {

    public synchronized static void publicarAvido(String aviso) {
        //Iniciar.painel.areaAviso.append(aviso + "\n");
    }

    public synchronized static void qtdConectados(String quantidade) {
        Iniciar.painel.labelConcAtivas.setText(quantidade);
    }

    public synchronized static void adicionarTabPannerComunicacao(ClientesConectados infor) {
        if (infor == null || infor.getMacAddres() == null) {
            return;
        }
        final String macAlvo = infor.getMacAddres().toUpperCase();
        final String tituloAba = infor.getBancada() + "_" + infor.getPosicao() + ":" + infor.getMacAddres();

        // Verifica se já existe uma aba para este MAC (caso de reconexão ou atualização)
        int tabExistenteIndex = -1;
        for (int i = 0; i < Iniciar.clientesConectados.tablePanneDialogCliente.getTabCount(); i++) {
            String titulo = Iniciar.clientesConectados.tablePanneDialogCliente.getTitleAt(i);
            Component compTab = Iniciar.clientesConectados.tablePanneDialogCliente.getComponentAt(i);
            String nomeComp = compTab != null ? compTab.getName() : null;
            if ((titulo != null && titulo.toUpperCase().contains(macAlvo))
                    || (nomeComp != null && nomeComp.equalsIgnoreCase(macAlvo))) {
                tabExistenteIndex = i;
                break;
            }
        }

        if (tabExistenteIndex >= 0) {
            // RECONEXÃO OU ATUALIZAÇÃO: aba já existe — atualiza título, labels, JTextArea e JProgressBar
            Iniciar.clientesConectados.tablePanneDialogCliente.setTitleAt(tabExistenteIndex, tituloAba);
            Component comp = Iniciar.clientesConectados.tablePanneDialogCliente.getComponentAt(tabExistenteIndex);
            if (comp instanceof JPanel) {
                JPanel painelExistente = (JPanel) comp;
                painelExistente.setName(infor.getMacAddres());
                for (Component c : painelExistente.getComponents()) {
                    if (c instanceof JScrollPane) {
                        JScrollPane scroll = (JScrollPane) c;
                        JTextArea novaArea = infor.getTextoArea();
                        if (novaArea == null) {
                            novaArea = new JTextArea();
                            infor.setTextoArea(novaArea);
                        }
                        novaArea.setEditable(false);
                        novaArea.setColumns(20);
                        novaArea.setRows(5);
                        novaArea.setBorder(javax.swing.BorderFactory.createTitledBorder("Respostas: " + infor.getMacAddres()));
                        if (scroll.getViewport().getView() != novaArea) {
                            scroll.setViewportView(novaArea);
                        }
                    } else if (c instanceof JProgressBar) {
                        JProgressBar novaBarraProgresso = infor.getBarraProgresso();
                        if (novaBarraProgresso == null) {
                            novaBarraProgresso = new JProgressBar(0, 100);
                            infor.setBarraProgresso(novaBarraProgresso);
                        }
                        if (c != novaBarraProgresso) {
                            novaBarraProgresso.setStringPainted(true);
                            novaBarraProgresso.setForeground(Color.BLUE);
                            novaBarraProgresso.setVisible(false);
                            novaBarraProgresso.setValue(0);
                            if (painelExistente.getLayout() instanceof GroupLayout) {
                                ((GroupLayout) painelExistente.getLayout()).replace(c, novaBarraProgresso);
                            } else {
                                painelExistente.remove(c);
                                painelExistente.add(novaBarraProgresso);
                            }
                        }
                    } else if (c instanceof JLabel) {
                        JLabel lbl = (JLabel) c;
                        String txt = lbl.getText();
                        if (txt != null) {
                            if (txt.startsWith("MAC:")) {
                                lbl.setText("MAC:" + infor.getMacAddres());
                            } else if (txt.startsWith("Bancada:")) {
                                lbl.setText("Bancada:" + infor.getBancada());
                            } else if (txt.startsWith("Posição:")) {
                                lbl.setText("Posição:" + infor.getPosicao());
                            }
                        }
                    }
                }
                painelExistente.revalidate();
                painelExistente.repaint();
                System.out.println("[ExecucaoAtividadesTela] Aba atualizada para MAC: " + infor.getMacAddres());
            }
            return;
        }

        // Aba não existe — cria normalmente (primeira conexão)
        JLabel labelNome = new JLabel();
        JLabel LabelMac = new JLabel();
        JLabel labelSetor = new JLabel();
        JLabel labelBancada = new JLabel();
        JLabel labelPosicao = new JLabel();
        JButton botaoLimpar = new JButton();
        JPanel painelModelo = new JPanel();

        JProgressBar barraprogresso = infor.getBarraProgresso();
        if (barraprogresso == null) {
            barraprogresso = new JProgressBar(0, 100);
            infor.setBarraProgresso(barraprogresso);
        }
        barraprogresso.setStringPainted(true);
        barraprogresso.setForeground(Color.BLUE);

        painelModelo.setName(infor.getMacAddres());

        JTextArea textoAreaTablePanne = infor.getTextoArea();
        if (textoAreaTablePanne == null) {
            textoAreaTablePanne = new JTextArea();
            infor.setTextoArea(textoAreaTablePanne);
        }

        JScrollPane barraRolagem = new JScrollPane();

        barraRolagem.setViewportView(textoAreaTablePanne);

        labelNome.setFont(new java.awt.Font("Tahoma", 1, 11)); // NOI18N
        labelNome.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
        labelNome.setText("Nome:");

        LabelMac.setFont(new java.awt.Font("Tahoma", 1, 11)); // NOI18N
        LabelMac.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
        LabelMac.setText("MAC:" + infor.getMacAddres());

        labelSetor.setFont(new java.awt.Font("Tahoma", 1, 11)); // NOI18N
        labelSetor.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
        labelSetor.setText("Setor:" + infor.getSetor());

        labelBancada.setFont(new java.awt.Font("Tahoma", 1, 11)); // NOI18N
        labelBancada.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
        labelBancada.setText("Bancada:" + infor.getBancada());

        labelPosicao.setFont(new java.awt.Font("Tahoma", 1, 11)); // NOI18N
        labelPosicao.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
        labelPosicao.setText("Posição:" + infor.getPosicao());

        botaoLimpar.setText("Limpar");
        botaoLimpar.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                Component view = barraRolagem.getViewport().getView();
                if (view instanceof JTextArea) {
                    ((JTextArea) view).setText("");
                }
            }
        });

        textoAreaTablePanne.setEditable(false);
        textoAreaTablePanne.setColumns(20);
        textoAreaTablePanne.setRows(5);
        textoAreaTablePanne.setBorder(javax.swing.BorderFactory.createTitledBorder("Respostas: " + infor.getMacAddres()));

        javax.swing.GroupLayout painelModeloLayout = new javax.swing.GroupLayout(painelModelo);
        painelModelo.setLayout(painelModeloLayout);
        painelModeloLayout.setHorizontalGroup(
                painelModeloLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
                        .addGroup(painelModeloLayout.createSequentialGroup()
                                .addContainerGap()
                                .addGroup(painelModeloLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
                                        .addComponent(barraRolagem)
                                        .addGroup(painelModeloLayout.createSequentialGroup()
                                                .addComponent(labelNome, javax.swing.GroupLayout.PREFERRED_SIZE, 141, javax.swing.GroupLayout.PREFERRED_SIZE)
                                                .addGap(40, 40, 40)
                                                .addComponent(LabelMac, javax.swing.GroupLayout.PREFERRED_SIZE, 163, javax.swing.GroupLayout.PREFERRED_SIZE)
                                                .addGap(40, 40, 40)
                                                .addComponent(labelBancada, javax.swing.GroupLayout.PREFERRED_SIZE, 151, javax.swing.GroupLayout.PREFERRED_SIZE)
                                                .addGap(40, 40, 40)
                                                .addComponent(labelPosicao, javax.swing.GroupLayout.PREFERRED_SIZE, 161, javax.swing.GroupLayout.PREFERRED_SIZE)
                                                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED, 121, Short.MAX_VALUE)
                                                .addComponent(botaoLimpar, javax.swing.GroupLayout.PREFERRED_SIZE, 91, javax.swing.GroupLayout.PREFERRED_SIZE))
                                        .addGroup(javax.swing.GroupLayout.Alignment.TRAILING, painelModeloLayout.createSequentialGroup()
                                                .addGap(0, 0, Short.MAX_VALUE)
                                                .addComponent(barraprogresso, javax.swing.GroupLayout.PREFERRED_SIZE, 203, javax.swing.GroupLayout.PREFERRED_SIZE)))
                                .addContainerGap())
        );
        painelModeloLayout.setVerticalGroup(
                painelModeloLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
                        .addGroup(painelModeloLayout.createSequentialGroup()
                                .addContainerGap()
                                .addComponent(barraRolagem, javax.swing.GroupLayout.DEFAULT_SIZE, 579, Short.MAX_VALUE)
                                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.UNRELATED)
                                .addGroup(painelModeloLayout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
                                        .addComponent(labelBancada, javax.swing.GroupLayout.PREFERRED_SIZE, 25, javax.swing.GroupLayout.PREFERRED_SIZE)
                                        .addComponent(LabelMac, javax.swing.GroupLayout.PREFERRED_SIZE, 25, javax.swing.GroupLayout.PREFERRED_SIZE)
                                        .addComponent(labelPosicao, javax.swing.GroupLayout.PREFERRED_SIZE, 25, javax.swing.GroupLayout.PREFERRED_SIZE)
                                        .addComponent(labelNome, javax.swing.GroupLayout.PREFERRED_SIZE, 25, javax.swing.GroupLayout.PREFERRED_SIZE)
                                        .addComponent(botaoLimpar))
                                .addGap(7, 7, 7)
                                .addComponent(barraprogresso, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                                .addContainerGap())
        );

        //tablePanneDialogCliente.addTab("MAC:", painelModelo);
        barraprogresso.setVisible(false);
        barraprogresso.setValue(0);
        Iniciar.clientesConectados.tablePanneDialogCliente.add(tituloAba, painelModelo);
    }

    public synchronized static void adicionarTabPannerVideo(ClientesConectados infor) {

        if (!verificarExistenciadeTabVideo(infor.getMacAddres())) {
            PainelVideoIndividual painelModeloVideo =  infor.getPainelVideo();
            painelModeloVideo.setName(infor.getMacAddres());
            
            tabPainelvideos.setTabPlacement(javax.swing.JTabbedPane.LEFT);

            javax.swing.GroupLayout jPanel1Layout = new javax.swing.GroupLayout(painelModeloVideo);
            painelModeloVideo.setLayout(jPanel1Layout);
            jPanel1Layout.setHorizontalGroup(
                    jPanel1Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
                            .addGap(0, 559, Short.MAX_VALUE)
            );
            jPanel1Layout.setVerticalGroup(
                    jPanel1Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
                            .addGap(0, 419, Short.MAX_VALUE)
            );

            Instancias.getVideosConectados().tabPainelvideos.add(infor.getBancada() + "_" + infor.getPosicao() + ":" + infor.getMacAddres(), painelModeloVideo);
        }
    }

    public synchronized static Boolean verificarExistenciadeTab(String MAC) {
        if (MAC == null) {
            return false;
        }
        String macUpper = MAC.toUpperCase();
        Boolean tem = false;
        for (int i = 0; i < Iniciar.clientesConectados.tablePanneDialogCliente.getTabCount(); i++) {
            String titulo = Iniciar.clientesConectados.tablePanneDialogCliente.getTitleAt(i);
            if (titulo != null && titulo.toUpperCase().contains(macUpper)) {
                tem = true;
                break;
            }
        }

        return tem;
    }

    public synchronized static Boolean verificarExistenciadeTabVideo(String MAC) {
        Boolean tem = false;
        for (int i = 0; i < Iniciar.QuadroVideos.tabPainelvideos.getTabCount(); i++) {
            if (Iniciar.QuadroVideos.tabPainelvideos.getTitleAt(i).contains(MAC)) {
                tem = true;
                break;
            }
        }

        return tem;
    }

    public static void removerTabPanneVideo(String Mac) {
        if (Mac == null || Mac.trim().isEmpty()) {
            return;
        }
        final String macNorm = Mac.toUpperCase();
        Runnable acao = () -> {
            System.out.println("qtd:" + Iniciar.QuadroVideos.tabPainelvideos.getTabCount());

            for (int i = Iniciar.QuadroVideos.tabPainelvideos.getTabCount() - 1; i >= 0; i--) {
                Component component = Iniciar.QuadroVideos.tabPainelvideos.getComponentAt(i);

                if (component instanceof JPanel) {
                    JPanel painelRemover = (JPanel) component;
                    String tiulo = painelRemover.getName();
                    System.out.println("mac remover:" + tiulo);

                    if (tiulo != null && tiulo.toUpperCase().contains(macNorm)) {
                        Iniciar.QuadroVideos.tabPainelvideos.removeTabAt(i);
                    }
                }
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            acao.run();
        } else {
            SwingUtilities.invokeLater(acao);
        }
    }

    public static void removerTabPanne(String Mac) {
        if (Mac == null || Mac.trim().isEmpty()) {
            return;
        }
        final String macNorm = Mac.toUpperCase();
        Runnable acao = () -> {
            // Se o cliente já reconectou antes da EDT processar a remoção, preserva a aba
            if (Instancias.getControlebaseIntancia().existeCliente(macNorm)) {
                return;
            }
            System.out.println("qtd:" + Iniciar.clientesConectados.tablePanneDialogCliente.getTabCount());

            for (int i = Iniciar.clientesConectados.tablePanneDialogCliente.getTabCount() - 1; i >= 0; i--) {
                Component component = Iniciar.clientesConectados.tablePanneDialogCliente.getComponentAt(i);
                String tituloAba = Iniciar.clientesConectados.tablePanneDialogCliente.getTitleAt(i);

                if (component instanceof JPanel) {
                    JPanel painelRemover = (JPanel) component;
                    String tiulo = painelRemover.getName();

                    if ((tiulo != null && tiulo.toUpperCase().contains(macNorm))
                            || (tituloAba != null && tituloAba.toUpperCase().contains(macNorm))) {
                        Iniciar.clientesConectados.tablePanneDialogCliente.removeTabAt(i);
                    }
                }
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            acao.run();
        } else {
            SwingUtilities.invokeLater(acao);
        }
    }

    public static void importarListaComandos() {
        JFileChooser fileChooser = new JFileChooser();

        List<String> array = new ArrayList<>();

        // Define o filtro para exibir apenas os tipos de arquivo desejados
        FileNameExtensionFilter filter = new FileNameExtensionFilter("Arquivos de texto (.txt, .ps1, .bat)", "txt", "ps1", "bat", "cmd");
        fileChooser.setFileFilter(filter);
        // Abre o File Chooser para selecionar um arquivo
        int returnValue = fileChooser.showOpenDialog(null);

        if (returnValue == JFileChooser.APPROVE_OPTION) {
            File arquivoSelecionado = fileChooser.getSelectedFile();

            String caminho = arquivoSelecionado.getAbsolutePath();
            array = Instancias.getExecucaoAtividadesInstacia().lerTxt(caminho);
            Iniciar.painel.areatextoExpandida.setText("");
            for (int i = 0; i < array.size(); i++) {
                Iniciar.painel.areatextoExpandida.append(array.get(i) + "\n");
            }
        }
    }
    
     public static void enviarMensagem(String receptor, String mensagem, JCheckBox permissaoAceite) {

        if (receptor.startsWith("Bancada:")) {
            Servicos.Instancias.getExecucaoAtividadesInstacia().enviarComando(textAreaEnviar, "bc", receptor.replaceAll("Bancada:", ""), permissaoAceite.isSelected());
        } else if (receptor.startsWith("Setor:")) {
            Servicos.Instancias.getExecucaoAtividadesInstacia().enviarComando(textAreaEnviar, "grupo", receptor.replaceAll("Setor:", ""), permissaoAceite.isSelected());
        } else {
            Servicos.Instancias.getExecucaoAtividadesInstacia().enviarComando(textAreaEnviar, "mac", receptor.replaceAll("Mac:", ""), permissaoAceite.isSelected());
        }
    }


    public static void enviarArquivo(String lbMaquina) {

        JFileChooser fileChooser = new JFileChooser();
        // Abre o File Chooser para selecionar um arquivo
        int returnValue = fileChooser.showOpenDialog(null);

        if (returnValue == JFileChooser.APPROVE_OPTION) {
            File arquivoSelecionado = fileChooser.getSelectedFile();
            String caminho = arquivoSelecionado.getAbsolutePath();
            //System.out.println("caminho:"+caminho);
            String nomeArquivo = arquivoSelecionado.getName();

            if (lbMaquina.startsWith("Bancada:")) {
                Instancias.getExecucaoAtividadesInstacia().enviarArquivo(caminho, "bc", lbMaquina.replaceAll("Bancada:", ""), nomeArquivo);
            } else if (lbMaquina.startsWith("Setor:")) {
                Instancias.getExecucaoAtividadesInstacia().enviarArquivo(caminho, "grupo", lbMaquina.replaceAll("Setor:", ""), nomeArquivo);
            } else {

                Instancias.getExecucaoAtividadesInstacia().enviarArquivo(caminho, "mac", lbMaquina.replaceAll("Mac:", ""), nomeArquivo);
            }

        }
    }
    

    public static void enviarMensagemTexto(String lbMaquina, JTextArea areaTexto) {
        if (lbMaquina.startsWith("Bancada:")) {
            Instancias.getExecucaoAtividadesInstacia().enviarMensagemTexto(areaTexto.getText(), "bc", lbMaquina.replaceAll("Bancada:", ""));
        } else if (lbMaquina.startsWith("Setor:")) {
            Instancias.getExecucaoAtividadesInstacia().enviarMensagemTexto(areaTexto.getText(), "grupo", lbMaquina.replaceAll("Setor:", ""));
        } else {
            Instancias.getExecucaoAtividadesInstacia().enviarMensagemTexto(areaTexto.getText(), "mac", lbMaquina.replaceAll("Mac:", ""));
        }
    }

    public static void autenticarNaRede(String login, String senha) {
        comandosServerCliente.AutenticadorRede(login, senha);
    }

    public synchronized static void preencharServices(ArrayList<String[]> dados) {
        //ArrayList<String[]> dados1 = dados;

        DefaultTableModel modelo = (DefaultTableModel) Iniciar.painel.tableaServicos.getModel();
        modelo.setNumRows(0);
        // Adicionando os dados do ArrayList ao DefaultTableModel
        for (String[] linha : dados) {
            modelo.addRow(linha);
        }
    }

    public static void setHabilitarEnvioMaquina(Boolean habilitar, String mac) {
        Instancias.getCarregarTableInstacia().setHabilitadoEnvio(habilitar, mac);

        System.out.println("Mac:" + mac + " habilitado para envio:" + habilitar);
    }

    public static void selectTablePane(String mac) {
        for (int i = 0; i < Iniciar.clientesConectados.tablePanneDialogCliente.getTabCount(); i++) {

            if (Iniciar.clientesConectados.tablePanneDialogCliente.getTitleAt(i).contains(mac)) {
                Iniciar.clientesConectados.tablePanneDialogCliente.setSelectedIndex(i);
            }
        }

    }
}

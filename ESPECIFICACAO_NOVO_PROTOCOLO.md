# Especificação Técnica do Novo Protocolo de Comunicação e Auto-Atualização (`SINC_V2`)

> **Público-alvo:** Documento projetado para IAs e engenheiros implementarem a refatoração do protocolo de comunicação entre [`ServerCliente_13_12`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/ServerCliente_13_12/ServerCliente/ServerTCP_MAC) (Servidor) e [`ClienteSemMaven`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/ClienteSemMaven) (Cliente), integrando [`starterCliente`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/starterCliente) e [`modulo_atualizacao`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/modulo_atualizacao).
>
> **Regra de leitura:** Esta especificação separa **(A) Estado Atual Observado** (bugs e limitações existentes hoje no código) e **(B) Arquitetura Alvo (`SINC_V2`)** (contrato normativo a ser implementado).

---

## 1. Objetivos da Refatoração

1. **Eliminar perda de comandos:** Garantir que 100% das estações conectadas recebam comandos enviados individualmente ou em massa (Bancada/Setor), eliminando o descarte silencioso quando múltiplos comandos chegam juntos no buffer TCP.
2. **Eliminar dúvidas sobre execução:** Introduzir correlação por `msgId` e confirmações explícitas (`ACK_RX`, `ACK_DONE`, `ACK_ERR`) para que o servidor rastreie o estado real de cada máquina.
3. **Otimizar velocidade e latência:** Remover `Thread.sleep(100)` dos loops de leitura, habilitar `TCP_NODELAY`, usar envio paralelo no servidor (`ExecutorService`) e framing binário com buffer de `64 KB`.
4. **Manter conexão única de controle:** Usar **apenas 1 socket TCP persistente por cliente** na porta `12346` (sem abrir canais UDP paralelos de comando nem novas conexões TCP por arquivo/comando).
5. **Auto-atualização Seletiva (Canário $\rightarrow$ Propagação) e Sem Consumo de RAM:**
   - Permitir testar em **3 ou 4 máquinas selecionadas** (por MAC/Bancada) e só depois propagar para **todas**.
   - **Zero arquivos em memória RAM:** não pré-carregar pacotes ou arquivos na abertura do servidor (visto que o servidor pode abrir várias vezes sem que clientes desligados conectem); ler metadados sob demanda (*lazy*) com cache leve em disco e transmitir em *streaming* direto do disco em blocos de `64 KB`.
   - **Persistência da política de atualização em disco:** máquinas que ficarem desligadas por dias recebem a atualização automaticamente assim que ligarem, caso estejam elegíveis na política salva.

---

## 2. Diagnóstico do Estado Atual (O que está sendo substituído)

| Camada | Comportamento Atual no Repositório | Defeito / Gargalo |
| :--- | :--- | :--- |
| **Leitura Cliente** | `ClienteTCP_MAC.aguardarMensagem()` agrupa linhas via `in.ready()` e passa só `textoRecebido.get(0)` para `ExecutarComando`, com `Thread.sleep(100)`. | Se 2 comandos chegarem juntos no buffer TCP e o 1º for `cmd:`, `ModuloCmd` executa só `get(0)` e descarta os demais. Linha vazia trava `textoRecebido`. |
| **Leitura Servidor** | `ComunicacaoClienteServer.run()` lê com `BufferedReader.readLine()` e executa `Thread.sleep(100)` por linha. | Cada linha de saída adiciona +100 ms artificiais (100 linhas $\ge$ 10s). Sem `SO_TIMEOUT` de leitura para detectar sockets mortos. |
| **Envio em Massa** | `ExecucaoAtividadesServer.enviarComando()`, `enviarArquivo()` e `enviarMensagemTexto()` iteram sequencialmente na thread chamadora (EDT) com `Thread.sleep(100)`. | 1 socket travado bloqueia/atrasa o envio para toda a bancada/setor e congela a UI. |
| **Keep-Alive** | Cliente usa `SO_TIMEOUT = 60000` e só envia `ping` após timeout; servidor não envia heartbeat ativo. | Conexões meio-abertas (half-open) ficam até 60s+ parecendo ativas. |
| **Transferência de Arquivos** | `ComunicacaoClienteServer.enviarArquivo()` usa buffer de `1024 B`; `receberArquivo.java` encerra quando `bytesRead < 1024` e mistura `BufferedReader` com `InputStream`. | Segmentação TCP `< 1024 B` corrompe arquivos no meio; `BufferedReader` pode consumir bytes binários do stream. |
| **Auto-Update** | `iniciarAtualizacaoAutomatica()` envia `"altcaminho://att"`, mas `ModuloSistema` checa `startsWith("//att//")`; envia só raiz (`file.isFile()`) em push para todo cliente fora da versão. | Mismatch de protocolo aborta o update; ignora subpastas (`lib\`); não permite escolher máquinas-alvo de teste (canário); recalcula SHA-256 do disco a cada conexão; risco de loop se versão compilada no `.exe` não mudar. |

---

## 3. Mapa de Portas e Canais (Invariantes de Rede)

| Porta | Protocolo | Papel no `SINC_V2` | Observação |
| :--- | :--- | :--- | :--- |
| **`8888`** | UDP | Descoberta de servidor (`DISCOVER_SERVER_REQUEST` / `DISCOVER_SERVER_RESPONSE`) | Mantido como está em `Conexao.java` / `BuscaServer`. |
| **`9`** | UDP | Wake-on-LAN (`WakeOnLan.java`) | Mantido como está. |
| **`5001`** | TCP | Streaming JPEG de tela (`ServerVideo.java`) | Mantido separado para não concorrer com latência de comandos. |
| **`12346`** | TCP | **Canal Único Multiplexado `SINC_V2`** (Auth, Heartbeat, Comandos, Respostas, Arquivos, Auto-Update) | Substitui o protocolo de texto puro + bytes crus atual. |

> [!IMPORTANT]
> **Por que NÃO usar UDP paralelo para comandos:** UDP não garante entrega nem ordenação em LAN (perdas silenciosas em switch/Wi-Fi/firewall). Implementar confirmação, retransmissão e deduplicação em cima de UDP recriaria um TCP menos confiável e exigiria mais uma porta aberta. Um **protocolo com framing binário + `ACK`s sobre o TCP `12346` já aberto** entrega velocidade equivalente em LAN com `ExecutorService` paralelo + `TCP_NODELAY`, mantendo 1 conexão por máquina.

---

## 4. Especificação do Framing Binário (`SINC_V2`)

### 4.1. Regras Gerais de Transporte
* **Biblioteca:** Java 8 puro (`java.io.DataInputStream` / `java.io.DataOutputStream` sobre `BufferedInputStream` / `BufferedOutputStream` de `65536` bytes). **Nunca** misturar `BufferedReader` no mesmo `Socket` após o uso binário.
* **Configuração do Socket (ambos os lados):**
  * `socket.setTcpNoDelay(true)` (desabilita algoritmo de Nagle — obrigatório para baixa latência de `ACK`s e comandos).
  * `socket.setKeepAlive(true)`
  * `socket.setSoTimeout(30_000)` no cliente e no servidor (alinhado com heartbeat a cada `10_000 ms`).
* **Serialização de escrita:** Cada sessão possui **1 método/fila de envio sincronizado (`enviarFrame`)** ou `BlockingQueue<Frame>` consumida por 1 única thread escritora (`WriterThread`), garantindo que threads concorrentes (heartbeat, respostas de `cmd`, chunks de arquivo) nunca intercalem bytes de frames distintos.
* **Constantes recomendadas:**
  * `PROTOCOL_VERSION = 2`
  * `CHUNK_SIZE = 65536` (64 KB)
  * `MAX_FRAME_SIZE = 16 * 1024 * 1024` (16 MB de proteção contra alocação inválida; arquivos maiores vão sempre em múltiplos `FILE_CHUNK` de 64 KB)
  * Codificação de strings no payload: `UTF-8`.

### 4.2. Layout do Frame na Rede (Big-Endian)

```text
+---------------+-------------------+-----------------------+-------------------------+
| type (1 byte) | msgId (8 bytes)   | length (4 bytes int)  | payload (length bytes)  |
+---------------+-------------------+-----------------------+-------------------------+
```

* **`type` (`byte` / uint8):** Código da operação (tabela na Seção 4.3).
* **`msgId` (`long`):** Identificador único de correlação (`AtomicLong` incremental no remetente; respostas/`ACK`s ecoam exatamente o `msgId` da requisição original; frames assíncronos sem correlação usam `0L`).
* **`length` (`int`):** Tamanho exato do payload em bytes (`0 <= length <= MAX_FRAME_SIZE`).
* **`payload` (`byte[length]`):** Dados em UTF-8 (delimitados por `|` / `\n`) ou bytes brutos em `FILE_CHUNK`.

### 4.3. Tabela de Opcodes (`MessageType`)

#### A. Sessão & Keep-Alive
| Código | Nome | Direção | Payload (UTF-8 / Binário) | Semântica |
| :--- | :--- | :--- | :--- | :--- |
| `0x01` | `HELLO` | C $\rightarrow$ S | `<mac>\|<versaoCliente>\|<manifestHashLocal>` | Identifica a estação e versão/hash instalado. |
| `0x02` | `AUTH_OK` | S $\rightarrow$ C | `<cadastrado:0\|1>\|<updateElegivel:0\|1>\|<versaoAlvo>\|<manifestHashAlvo>` | Autenticação aceita; só indica atualização (`updateElegivel=1`) se a máquina estiver incluída na política de rollout vigente. |
| `0x03` | `AUTH_ERR` | S $\rightarrow$ C | `<motivo>` | Rejeição (ex.: `MAC_INVALIDO`). |
| `0x04` | `PING` | C $\leftrightarrow$ S | vazio (`length = 0`) | Heartbeat enviado a cada `10s` se ocioso. |
| `0x05` | `PONG` | C $\leftrightarrow$ S | vazio (`length = 0`) | Resposta imediata ecoando o `msgId` do `PING`. |

#### B. Execução de Comandos & Rastreamento
| Código | Nome | Direção | Payload | Semântica |
| :--- | :--- | :--- | :--- | :--- |
| `0x10` | `CMD_EXEC` | S $\rightarrow$ C | `<flags:1byte><subtipo\|conteudo>` | `flags` bit 0 (`0x01`) = exigir confirmação do usuário (`aceitar:`). `subtipo`: `CMD`, `SCRIPT`, `PR`, `MSG`, `SERVICES_LIST`, `NET_AUTH`, etc. |
| `0x11` | `CMD_OUTPUT` | C $\rightarrow$ S | `<texto_utf8>` | Chunk de saída em tempo real (stdout/stderr ou bloco agrupado); ecoa `msgId` do `CMD_EXEC`. |
| `0x12` | `ACK_RX` | C $\rightarrow$ S | vazio | **Confirmação imediata de recebimento** antes de iniciar a execução (ecoa `msgId`). |
| `0x13` | `ACK_DONE` | C $\rightarrow$ S | `<exitCode>\|<resumo>` | Confirmação de término com sucesso (ecoa `msgId`). |
| `0x14` | `ACK_ERR` | C $\rightarrow$ S | `<motivo>` | Falha ou recusa pelo usuário (ecoa `msgId`). |

#### C. Transferência Genérica de Arquivos (`FILE_*`)
| Código | Nome | Direção | Payload | Semântica |
| :--- | :--- | :--- | :--- | :--- |
| `0x20` | `FILE_START` | S $\rightarrow$ C | `<escopo>\|<caminhoRelativo>\|<tamanhoLong>\|<sha256Hex>` | `escopo`: `DEST` (pasta configurada) ou `UPDATE` (pasta `\atualizacao\`). |
| `0x21` | `FILE_CHUNK` | S $\rightarrow$ C | `[bytes brutos <= 65536]` | Bloco binário pertencente ao `msgId` de transferência. |
| `0x22` | `FILE_END` | S $\rightarrow$ C | vazio | Indica fim dos bytes do arquivo identificado pelo `msgId`. |
| `0x23` | `FILE_ACK` | C $\rightarrow$ S | `<status:OK\|HASH_ERR\|IO_ERR>\|<detalhe>` | Cliente validou SHA-256 e fechou o arquivo. |
| `0x24` | `SET_DEST_DIR` | S $\rightarrow$ C | `<caminhoAbsoluto>` | Altera diretório de gravação de arquivos `DEST` (`FILE_ACK` confirma validade). |

#### D. Auto-Atualização Seletiva Pull-Based (`UPDATE_*`)
| Código | Nome | Direção | Payload | Semântica |
| :--- | :--- | :--- | :--- | :--- |
| `0x30` | `UPDATE_MANIFEST_REQ` | C $\rightarrow$ S | `<versaoCliente>\|<manifestHashLocal>` | Cliente elegível detectou diferença no `AUTH_OK` (ou recebeu `UPDATE_AVAILABLE`) e solicita o manifesto. |
| `0x31` | `UPDATE_MANIFEST_RESP` | S $\rightarrow$ C | `<versaoAlvo>\|<manifestHashAlvo>\|<qtd>\n<relPath>\|<size>\|<sha256>\n...` | Lista recursiva leve dos arquivos na pasta de atualização do servidor (ou `ERR:<motivo>` se pasta inválida/não elegível). |
| `0x32` | `UPDATE_FILES_REQ` | C $\rightarrow$ S | `<relPath1>\n<relPath2>\n...` | Cliente solicita **apenas** os arquivos cujo SHA-256 local difere ou está ausente. |
| `0x33` | `UPDATE_READY` | C $\rightarrow$ S | `<versaoAlvo>\|<manifestHashAlvo>` | Cliente baixou e validou SHA-256 de todos os arquivos em `\atualizacao\` e vai reiniciar. |
| `0x34` | `UPDATE_ERR` | C $\rightarrow$ S | `<motivo>` | Falha de disco/hash; `\atualizacao\` foi descartado e cliente permanece na versão atual. |
| `0x35` | `UPDATE_AVAILABLE` | S $\rightarrow$ C | `<versaoAlvo>\|<manifestHashAlvo>` | Notificação push leve enviada quando o admin libera a atualização para clientes que já estão conectados. |

---

## 5. Máquina de Estados e Fluxos Críticos

### 5.1. Envio Confiável de Comandos com Rastreamento (`CommandTracker`)
```mermaid
stateDiagram-v2
    [*] --> PENDING: Servidor cria msgId para cada MAC alvo
    PENDING --> SENT: WriterThread envia CMD_EXEC
    SENT --> ACK_RX: Cliente recebe frame (< 3s)
    SENT --> TIMEOUT_RX: Sem ACK_RX em 3s -> marca alerta/offline
    ACK_RX --> EXECUTING: Modulo executa e envia CMD_OUTPUT(s)
    EXECUTING --> DONE: Cliente envia ACK_DONE(exitCode)
    EXECUTING --> ERROR: Cliente envia ACK_ERR(motivo)
```

* **Envio em paralelo no servidor:** Ao enviar para Bancada ou Setor, o servidor gera um `batchId` (com 1 `msgId` por cliente) e submete o envio a um `ExecutorService` (`Executors.newFixedThreadPool(16)`), nunca bloqueando a Event Dispatch Thread (EDT) do Swing.
* **Fim do descarte no cliente:** A thread leitora do cliente (`ReaderLoop`) lê exatamente `1` frame completo por vez via `DataInputStream.readFully(...)` e despacha imediatamente para um pool de execução (`ExecutorService` de workers no cliente), sem `in.ready()` e sem `Thread.sleep(100)`.
* **Serialização de escrita no cliente:** Toda resposta (`ACK_RX`, `CMD_OUTPUT`, `ACK_DONE`, `PONG`) passa por um único método `enviarFrame(...)` sincronizado (ou `BlockingQueue`) no `ArmazenarInstacias`.

---

### 5.2. Política de Rollout Seletivo + Zero Cache de Arquivos em RAM

O fluxo foi desenhado especificamente para cenários em que:
1. O administrador **testa primeiro em 3 ou 4 máquinas** antes de propagar para o laboratório inteiro.
2. O servidor é **aberto e fechado várias vezes** sem que todas as estações sejam ligadas na mesma sessão.
3. **Não há retenção de binários em memória RAM.**

#### A. Política Persistida em Disco (`C:\SINC_DRIVER\update_policy.properties`)
Em vez de manter apenas uma variável volátil em código, o servidor persiste a política em disco (editável pela interface do servidor e inicializada a partir de `configuracao.currentVersionClient` caso o arquivo ainda não exista):

```properties
# Modo de distribuição: NENHUMA | SELETIVO | TODAS
modo=SELETIVO
# Versão alvo configurada pelo administrador
versao_alvo=6
# Pasta origem dos arquivos novos no servidor
pasta_atualizacoes=C:\\SINC_DRIVER\\Atualizacoes
# Lista de MACs autorizados quando modo=SELETIVO (separados por vírgula)
alvos_mac=00-E0-4C-68-01-AA,00-E0-4C-68-01-AB,F4-4D-30-AA-BB-CC
# Opcional: bancadas autorizadas quando modo=SELETIVO (ex: B01)
alvos_bancada=
```

* **Ciclo típico de uso pelo administrador:**
  1. Copia os novos arquivos para `C:\SINC_DRIVER\Atualizacoes`.
  2. Na interface do servidor (aba/diálogo de Atualização), define a nova versão (ex.: `"6"`), marca `modo = SELETIVO` e seleciona os **3 ou 4 computadores de teste** (por MAC ou seleção na tabela).
  3. Apenas essas 3–4 máquinas recebem `updateElegivel=1` (via `AUTH_OK` ao conectar, ou via `UPDATE_AVAILABLE` se já estiverem online), baixam a atualização e reiniciam.
  4. As demais máquinas da sala permanecem intactas (sem download, sem reinício).
  5. Após validar nos testes, o administrador altera para `modo = TODAS`. Máquinas já ligadas recebem `UPDATE_AVAILABLE` na hora; máquinas desligadas que só ligarem dias depois receberão `updateElegivel=1` no próximo `HELLO` porque a política está persistida em disco!

#### B. Estratégia *Lazy Metadata + Streaming Direto do Disco* (Zero Binários na RAM)
1. **Na inicialização do servidor:**
   * O servidor lê apenas `update_policy.properties` (arquivo de texto minúsculo).
   * **Não** abre nem lê os binários de `C:\SINC_DRIVER\Atualizacoes` no boot! Se o servidor for aberto apenas para monitoramento sem nenhum cliente elegível conectar, o custo de RAM e I/O de atualização é **zero**.
2. **Cache leve de hashes em disco (`C:\SINC_DRIVER\manifest_cache.txt`):**
   * Formato por linha: `relPath|size|lastModified|sha256`.
   * Quando o primeiro cliente elegível solicita atualização (ou o admin clica em "Validar/Propagar Pacote"), o servidor percorre `C:\SINC_DRIVER\Atualizacoes` comparando `(size, lastModified)` de cada arquivo com o `manifest_cache.txt`.
   * **Só calcula SHA-256 dos arquivos que mudaram ou são novos**, gravando o `manifest_cache.txt` atualizado em disco e mantendo em RAM apenas a lista leve de metadados (`relPath`, `size`, `sha256` — poucos KB) e o `manifestHashAlvo`.
3. **Transferência em *Streaming* direto do disco:**
   * Quando um cliente envia `UPDATE_FILES_REQ`, o servidor adquire uma permissão de `Semaphore(4, true)` (máximo de 4 transferências simultâneas para não saturar I/O de disco nem rede).
   * Para cada arquivo solicitado, abre `FileInputStream` diretamente do disco, lê em blocos de `64 KB` (`byte[65536]`) e envia cada bloco como `FILE_CHUNK`, liberando imediatamente o stream e o buffer ao concluir.
   * **Consumo máximo de memória em transferência:** $\le 4 \times 64\text{ KB} = 256\text{ KB}$, independentemente do tamanho ou quantidade de arquivos na pasta.

#### C. Diagrama de Sequência da Auto-Atualização Seletiva

```mermaid
sequenceDiagram
    autonumber
    participant C as Cliente (ClienteTCP_MAC)
    participant S as Servidor (ServerTCP_MAC)
    participant D as Disco Servidor (Atualizacoes + policy)
    participant W as starterCliente
    participant U as modulo_atualizacao

    C->>S: HELLO (mac | versaoLocal | manifestHashLocal)
    S->>D: Verifica update_policy (modo, alvos, versaoAlvo)

    alt Máquina NÃO elegível (modo=NENHUMA ou MAC fora de alvos)
        S-->>C: AUTH_OK (cadastrado | updateElegivel=0 | versaoLocal | "")
        Note over C,S: Opera normalmente sem atualizar
    else Máquina elegível (SELETIVO com MAC/bancada ou TODAS)
        S->>D: Lazy check do manifesto (só recalcula SHA-256 se size/mtime mudou)
        S-->>C: AUTH_OK (cadastrado | updateElegivel=1 | versaoAlvo | manifestHashAlvo)
        alt versaoLocal != versaoAlvo E manifestHashLocal != manifestHashAlvo
            C->>S: UPDATE_MANIFEST_REQ
            S-->>C: UPDATE_MANIFEST_RESP (relPath, size, sha256)
            C->>C: Compara SHA-256 local em <user.dir> e pede só arquivos divergentes
            alt Há arquivos faltantes/divergentes
                C->>S: UPDATE_FILES_REQ (lista filtrada)
                Note over S: Adquire Semaphore(4) — lê direto do disco em streaming 64 KB
                loop Para cada arquivo solicitado
                    S->>C: FILE_START (UPDATE | relPath | size | sha256)
                    S->>C: FILE_CHUNK (64 KB) ...
                    S->>C: FILE_END
                    C->>C: Grava em \atualizacao\<relPath> e valida SHA-256
                    C-->>S: FILE_ACK (OK ou HASH_ERR)
                end
            end
            C->>C: Grava update_state.properties (versaoAlvo, manifestHashAlvo)
            C-->>S: UPDATE_READY
            C->>W: stdout "codigodeatualizacao:12345" + System.exit(33)
            W->>U: Inicia modulo_atualizacao.exe e encerra (System.exit(0))
            U->>U: Aguarda lock de Cliente.exe, move \atualizacao\ -> raiz via robocopy /S /E /mov
            U->>W: Relança starterCliente.exe e finaliza
            W->>C: Inicia novo Cliente.exe
            C->>S: HELLO -> Ativo/Atualizado
        end
    end

    opt Admin altera política com clientes já conectados (ex: seleciona MACs ou muda para TODAS)
        S->>C: UPDATE_AVAILABLE (versaoAlvo | manifestHashAlvo)
        Note over C: Dispara UPDATE_MANIFEST_REQ seguindo o fluxo acima
    end
```

---

## 6. Regras de Implementação por Módulo

### 6.1. Servidor (`ServerCliente_13_12`)
1. **Novos componentes sugeridos (pacote `Protocolo/` ou `Servicos/`):**
   * `Frame.java` & `MessageType.java`: enum dos opcodes (`0x01..0x35`) + serialização/desserialização em `DataInputStream` / `DataOutputStream` com proteção de `MAX_FRAME_SIZE`.
   * `PoliticaAtualizacao.java` & `GerenciadorAtualizacao.java` (Singleton em `Instancias`):
     * Lê/salva `C:\SINC_DRIVER\update_policy.properties` (`modo`, `versao_alvo`, `pasta_atualizacoes`, `alvos_mac`, `alvos_bancada`).
     * Método `boolean isElegivel(String mac, String bancada)`: retorna `true` apenas se `modo == TODAS` ou (`modo == SELETIVO` e o MAC/bancada estiver na lista).
     * Método *lazy* `ManifestoAtualizacao obterManifesto()`: compara `(size, lastModified)` em `pasta_atualizacoes` contra `manifest_cache.txt`, recalculando SHA-256 apenas dos arquivos alterados, sem armazenar bytes de arquivos na RAM.
     * `Semaphore(4, true)` para envio de arquivos em *streaming* direto do disco com buffer de `64 KB`.
     * Método `notificarClientesElegiveis()`: envia `UPDATE_AVAILABLE` (`0x35`) apenas para clientes já conectados cujo `isElegivel(...)` seja `true` e que ainda não estejam na versão/hash alvo.
   * **UI no [`painel.java`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/ServerCliente_13_12/ServerCliente/ServerTCP_MAC/src/Iniciar/painel.java):**
     * No fluxo de atualização (`jComboBox1` / diálogo de atualização), permitir:
       1. Editar `versao_alvo` sem precisar recompilar o servidor.
       2. Escolher `Desativado` / `Somente selecionadas (Teste)` (adicionando MACs selecionados na `tableInterface`) / `Todas as máquinas`.
       3. Botão `Aplicar e Notificar Conectados` (salva política, atualiza manifesto *lazy* e envia `UPDATE_AVAILABLE` aos elegíveis online).
   * `RastreadorComandos.java`: registra `msgId -> {mac, status, timestamp}` e dispara alerta se `ACK_RX` não chegar em `3000 ms`.
2. **Refatoração em [`ComunicacaoClienteServer.java`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/ServerCliente_13_12/ServerCliente/ServerTCP_MAC/src/Servicos/ComunicacaoClienteServer.java):**
   * Substituir `BufferedReader` / `PrintWriter` / `BufferedWriter` por `DataInputStream` / `DataOutputStream` + fila de escrita serializada (`WriterThread` / método `enviarFrame` sincronizado).
   * Configurar `socket.setTcpNoDelay(true)` e `socket.setSoTimeout(30_000)`.
   * Remover `Thread.sleep(100)` do loop de leitura.
   * Remover `iniciarAtualizacaoAutomatica()` (push cego no `autenticarCliente()`); consultar `GerenciadorAtualizacao.isElegivel(...)` no `HELLO` para preencher `updateElegivel` no `AUTH_OK`, e atender `UPDATE_MANIFEST_REQ` / `UPDATE_FILES_REQ` sob demanda.
3. **Refatoração em [`ExecucaoAtividadesServer.java`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/ServerCliente_13_12/ServerCliente/ServerTCP_MAC/src/Servicos/ExecucaoAtividadesServer.java):**
   * Usar `ExecutorService` (`poolEnvio`) para disparar `CMD_EXEC` e `FILE_START/CHUNK/END` em paralelo para múltiplos clientes de um setor/bancada.
   * Remover todos os `Thread.sleep(100)` entre iterações de clientes.
4. **Refatoração em [`CarregarTable.java`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/ServerCliente_13_12/ServerCliente/ServerTCP_MAC/src/Servicos/CarregarTable.java):**
   * Adicionar debounce (`javax.swing.Timer` de `150 ms`) em `tabelaConectados()` para consolidar rajadas de reconexão em uma única atualização da `JTable` na EDT.

### 6.2. Cliente (`ClienteSemMaven`)
1. **Substituição de `BufferedReader`/`PrintWriter` em [`ClienteTCP_MAC.java`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/ClienteSemMaven/src/clientetcp_mac/ClienteTCP_MAC.java) e [`ArmazenarInstacias.java`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/ClienteSemMaven/src/clientetcp_mac/ArmazenarInstacias.java):**
   * Usar `DataInputStream` e `DataOutputStream` com `setTcpNoDelay(true)` e `setSoTimeout(30_000)`.
   * Thread dedicada de Heartbeat (`PING` a cada `10_000 ms` se ocioso; fecha socket se `PONG` falhar ou timeout estourar).
   * Loop único `lerFrames()`: lê 1 frame por vez (`type`, `msgId`, `length`, `payload`), remove `Thread.sleep(100)` e remove a lógica de `in.ready()`.
   * Para `CMD_EXEC`: responde `ACK_RX` imediatamente na thread leitora e submete a execução a um `ExecutorService` (`CommandWorkers`), garantindo que comandos longos não bloqueiem `PING`/`PONG` nem outros comandos.
2. **Eliminação de [`receberArquivo.java`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/ClienteSemMaven/src/clientetcp_mac/receberArquivo.java) legado:**
   * A recepção de arquivos ocorre diretamente pelo handler de `FILE_START` / `FILE_CHUNK` / `FILE_END`:
     * Grava inicialmente em `<destino>.tmp`, cria diretórios pais (`Files.createDirectories`), calcula SHA-256 em streaming durante a escrita e só faz move atômico se `bytesRecebidos == tamanhoDeclarado` e `sha256` conferir.
     * Em seguida envia `FILE_ACK` (`OK` ou `HASH_ERR`).
3. **Proteção anti-loop na Auto-Atualização:**
   * Ao iniciar, lê `<user.dir>\update_state.properties` (se existir) para obter `lastManifestHash` e `lastVersion`.
   * Ao receber `AUTH_OK` (com `updateElegivel=1`) ou `UPDATE_AVAILABLE`:
     * Só dispara `UPDATE_MANIFEST_REQ` se `!versaoLocalEfetiva.equals(versaoAlvo) && !lastManifestHash.equals(manifestHashAlvo)`.
     * Ao concluir o download em `\atualizacao\`, grava `\atualizacao\update_state.properties` com `versaoAlvo` e `manifestHashAlvo` para que seja movido junto para `<user.dir>`.
     * **Resultado:** Mesmo se o novo `Cliente.exe` mantiver constante de versão antiga compilada, o `manifestHash` impede loop infinito; e qualquer alteração posterior nos arquivos ou versão no servidor gera novo `manifestHashAlvo`.
4. **Atualização dos Módulos ([`ModuloCmd.java`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/ClienteSemMaven/src/clientetcp_mac/modulos/impl/ModuloCmd.java) e demais `IModulo`):**
   * Recebem `(long msgId, String payload)` e enviam saídas via `instancias.enviarOutput(msgId, texto)` (agrupando rajadas em blocos de ~4 KB / 50 ms) e conclusão via `enviarAckDone(msgId, exitCode, "")` ou `enviarAckErr(msgId, erro)`.

### 6.3. Supervisor e Atualizador (`starterCliente` e `modulo_atualizacao`)
1. **[`inicarCliente.java`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/starterCliente/src/startercliente/inicarCliente.java):**
   * Ao detectar `codigodeatualizacao:12345`, encerrar `Cliente.exe`, iniciar `modulo_atualizacao.exe` e chamar `System.exit(0)` para liberar imediatamente qualquer lock sobre o próprio `starterCliente.exe`.
2. **[`Atualizar.java`](file:///c:/Users/LAB_01/Documents/SINC_DRIVER/Server-Socket/modulo_atualizacao/src/newpackage/Atualizar.java):**
   * Aguardar o encerramento dos processos (`Cliente.exe` / `PID_Starter`) tentando excluir/verificar lock com `Thread.sleep(200)` e timeout máximo (ex.: 15s) em vez de loop infinito sem pausa.
   * Executar `robocopy "<user.dir>\\atualizacao" "<user.dir>" /S /E /W:2 /R:3 /MOV` para mover todos os arquivos e subpastas (inclusive `lib\*` e `update_state.properties`).
   * Remover pasta vazia `\atualizacao\` e iniciar `starterCliente.exe`.

---

## 7. Checklist de Invariantes e Critérios de Aceitação

- [ ] **Zero `Thread.sleep` em loops de leitura de socket** (cliente e servidor).
- [ ] **Zero leitura mista** (`BufferedReader` + `InputStream` bruto) após o setup binário.
- [ ] **Zero arquivos binários retidos na RAM** pelo módulo de atualização do servidor (apenas metadados *lazy* + streaming de `64 KB` direto do disco).
- [ ] **`TCP_NODELAY = true`** habilitado em ambos os lados na porta `12346`.
- [ ] **Escrita serializada por sessão** (nenhuma thread escreve diretamente no `Socket` fora da fila/método sincronizado de frames).
- [ ] **Comandos em rajada:** Enviar 10 comandos `cmd:` consecutivos em < 100 ms resulta na execução de todos os 10 no cliente (nenhum descartado).
- [ ] **Rastreabilidade:** Toda execução de comando gera `ACK_RX` imediato (< 1s em LAN) seguido de `ACK_DONE` ou `ACK_ERR` correlacionados pelo mesmo `msgId`.
- [ ] **Queda silenciosa detectada em <= 30s:** Desconectar cabo/Wi-Fi de uma estação derruba a sessão no servidor dentro de `30s` e reconecta automaticamente quando a rede voltar.
- [ ] **Rollout canário (3–4 máquinas) $\rightarrow$ Propagação geral:** No modo `SELETIVO`, apenas as máquinas selecionadas atualizam; ao mudar para `TODAS`, máquinas online recebem `UPDATE_AVAILABLE` imediatamente e máquinas desligadas atualizam ao ligar dias depois (mesmo após vários reinícios do servidor).
- [ ] **Resiliência a queda no update:** Corromper/interromper a conexão durante o download descarta `\atualizacao\` e mantém a estação operante na versão antiga.

---

## 8. Estratégia de Migração (Compatibilidade)

1. **Migração Direta em Laboratório (Big Bang):** Atualizar `ServerTCP_MAC` e distribuir o novo `Cliente.exe` via imagem ou compartilhamento `z:\`.
2. **Transição Assistida (Compatibilidade no Servidor — Opcional):**
   * Após `accept()`, usar `PushbackInputStream` para inspecionar os primeiros bytes:
     * Se começar com o magic header `SINC2` (opcional no início do canal `SINC_V2`), entra no handler binário `SINC_V2`.
     * Caso contrário (texto ASCII `MAC:VERSAO\n`), cai no handler legado apenas para entregar a última atualização aos clientes antigos.
   * Após migrar todas as estações, remove-se o caminho legado.

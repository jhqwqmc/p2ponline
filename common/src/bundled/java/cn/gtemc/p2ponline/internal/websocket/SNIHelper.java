package cn.gtemc.p2ponline.internal.websocket;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import java.net.Socket;
import java.util.Collections;

// Use the Java 8 SNI API in the bundled WebSocket client
final class SNIHelper {
    private SNIHelper() {
    }

    static void setServerNames(Socket socket, String[] hostnames) {
        if (!(socket instanceof SSLSocket) || hostnames == null || hostnames.length == 0) return;
        SSLSocket tls = (SSLSocket) socket;
        SSLParameters parameters = tls.getSSLParameters();
        // TLS allows one host_name per socket
        parameters.setServerNames(Collections.singletonList(new SNIHostName(hostnames[0])));
        tls.setSSLParameters(parameters);
    }
}

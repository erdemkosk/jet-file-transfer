/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package com.mycompany.filetransferwithui.connections;

import com.mycompany.filetransferwithui.models.AppSettings;
import com.mycompany.filetransferwithui.models.FileItemModel;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.concurrent.BlockingQueue;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 *
 * @author mek
 */
public class FileServer extends TcpConnections implements Runnable {

    private ServerSocketChannel serverChannel = null;

    public FileServer(AppSettings setting, BlockingQueue<FileItemModel> fileQueue) {
        this.threadName = "FileServerThread";
        this.portNumber = setting.getPortNumber();
        this.folderPath = setting.getSaveFolderPath();
        this.setting = setting;
        generateSocket(portNumber);
        this.fileQueue = fileQueue;

    }

    @Override
    public void waitFilesFromConnection() {
        clientNotification();
        super.waitFilesFromConnection(); //To change body of generated methods, choose Tools | Templates.
    }

    public void start() {

        if (thread == null) {
            thread = new Thread(this, threadName);
            thread.setDaemon(true);
            thread.start();
        }
    }

    @Override
    public void run() {
        try {
            sendFileToConnection();
        } catch (IOException ex) {
            Logger.getLogger(FileClient.class.getName()).log(Level.SEVERE, null, ex);
        }
        while (isRunning == true) {

            waitFilesFromConnection();
        }

    }

    private void generateSocket(int portNumber) {
        ServerSocketChannel opened = null;
        try {
            opened = ServerSocketChannel.open();
            // Accepted sockets inherit SO_RCVBUF from the listening socket, and
            // only a value set before bind reaches the handshake.
            tuneBeforeBind(opened);
            opened.bind(new InetSocketAddress(portNumber));
            // Published only once it is bound: an unbound channel in the field
            // made accept() throw NotYetBoundException, which is unchecked, so
            // it escaped the catch below, killed the server thread and left
            // every queued file on "Waiting" with nothing reported.
            serverChannel = opened;
        } catch (IOException ex) {
            if (opened != null) {
                try {
                    opened.close();
                } catch (IOException ignored) {
                    // Nothing useful left to do with a channel we are dropping.
                }
            }
            serverChannel = null;
            Logger.getLogger(FileServer.class.getName())
                    .log(Level.SEVERE, "Could not listen on port " + portNumber, ex);
        }
    }

    private void notifyClientConnectedRequested(String destinationIP) {
        for (int i = 0; i < observers.size(); i++) {
            observers.get(i).clientConnectedRequested(destinationIP);
        }
    }

    private void clientNotification() {
        // Read once: shutdown() clears the field from another thread.
        ServerSocketChannel listening = serverChannel;
        if (!hasActiveConnection() && acceptingConnections && listening != null) {
            try {
                SocketChannel accepted = listening.accept();
                if (accepted == null) {
                    return; // only possible on a non-blocking channel
                }
                tuneAfterConnect(accepted);
                resetConnectionCloseState();
                attachChannel(accepted);

                String clientIP = accepted.getRemoteAddress().toString();
                String[] parts = clientIP.split(":");
                String ip = parts[0].replace("/", "");
                notifyClientConnectedRequested(ip);
            } catch (IOException ex) {
                Logger.getLogger(FileServer.class.getName()).log(Level.SEVERE, null, ex);
            }
        }
    }

    public void setAcceptingConnections(boolean acceptingConnections) {
        this.acceptingConnections = acceptingConnections;
    }

    public void shutdown() {
        stopRunning();
        try {
            releaseConnection();
        } catch (IOException ex) {
            Logger.getLogger(FileServer.class.getName()).log(Level.WARNING, "Failed to release server connection", ex);
        }
        if (serverChannel != null && serverChannel.isOpen()) {
            try {
                serverChannel.close();
            } catch (IOException ex) {
                Logger.getLogger(FileServer.class.getName()).log(Level.WARNING, "Failed to close server socket", ex);
            }
            serverChannel = null;
        }
    }

}

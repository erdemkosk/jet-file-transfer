/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package com.mycompany.filetransferwithui.connections;

import com.google.gson.Gson;
import com.mycompany.filetransferwithui.helpers.Helpers;
import com.mycompany.filetransferwithui.interfaces.ITcpIp;
import com.mycompany.filetransferwithui.interfaces.ITcpIpObserver;
import com.mycompany.filetransferwithui.models.AppSettings;
import com.mycompany.filetransferwithui.models.FileItemModel;
import com.mycompany.filetransferwithui.models.FileTransferModel;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.BlockingQueue;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.apache.commons.io.FileUtils;

/**
 *
 * @author Mustafa Erdem Köşk<erdemkosk@gmail.com>
 */
public class TcpConnections implements ITcpIp {

    /** Chunk size for file reads/writes and the socket stream buffers. */
    protected static final int TRANSFER_BUFFER_SIZE = 256 * 1024;

    protected long totalTransferedBytesInoneSecondSend = 0;
    protected long totalTransferedBytesInoneSecondGet = 0;
    protected int countSend = 0;
    protected int countGet = 0;
    protected long deltaTimeGet = 0;
    protected long deltaTimePost = 0;
    protected Timer timerGet;
    protected Timer timerPost;
    protected Thread thread;
    protected String threadName;
    protected Socket socket = null;
    protected AppSettings setting;
    protected String folderPath;
    protected boolean isRunning = true;
    protected volatile boolean acceptingConnections = true;
    protected int portNumber;
    protected ArrayList<ITcpIpObserver> observers = new ArrayList<ITcpIpObserver>();
    protected BlockingQueue<FileItemModel> fileQueue;
    protected BufferedInputStream bis;
    protected DataInputStream dis;
    protected BufferedOutputStream bos;
    protected DataOutputStream dos;
    protected Gson gson = new Gson();

    protected void runTimerGet(FileItemModel model) {
        timerGet = new Timer();

        timerGet.scheduleAtFixedRate(new TimerTask() {

            @Override
            public void run() {

                deltaTimeGet++;

                long transferSpeed = totalTransferedBytesInoneSecondGet;
                totalTransferedBytesInoneSecondGet = 0;

                model.setSpeedBytesPerSecond(transferSpeed);
                model.setTime(Helpers.NumericHelper.convertSecondsToHMmSs(deltaTimeGet));
                model.setTransferSpeed(FileUtils.byteCountToDisplaySize(transferSpeed).toLowerCase(Locale.ENGLISH) + "/s");
            }
        }, 0, 1000);

    }

    protected void stopTimerGet() {

        deltaTimeGet = 0;
        if (timerGet != null) {
            timerGet.cancel();
        }
    }

    protected void runTimerPost(FileItemModel model) {
        timerPost = new Timer();

        timerPost.scheduleAtFixedRate(new TimerTask() {

            @Override
            public void run() {

                deltaTimePost++;

                long transferSpeed = totalTransferedBytesInoneSecondSend;
                totalTransferedBytesInoneSecondSend = 0;

                model.setSpeedBytesPerSecond(transferSpeed);
                model.setTime(Helpers.NumericHelper.convertSecondsToHMmSs(deltaTimePost));
                model.setTransferSpeed(FileUtils.byteCountToDisplaySize(transferSpeed).toLowerCase(Locale.ENGLISH) + "/s");
            }
        }, 0, 1000);

    }

    protected void stopTimerPost() {

        deltaTimePost = 0;
        if (timerPost != null) {
            timerPost.cancel();
        }
    }

    public ArrayList<FileItemModel> generateItemModels(List<File> fileList) throws IOException {

        ArrayList<FileItemModel> models = new ArrayList<>();
        ArrayList<File> folders = new ArrayList<>();

        notifyThreadNeedTimeToFectchRequested(); // threde zaman lazım diyorum

        for (File file : fileList) {
            if (file.isDirectory() == true) { // Eleminate folders
                folders.add(file);
                continue;
            }
            String name = file.getName();

            FileItemModel model = new FileItemModel(name, 0, "00:00", "Waiting", file);
            notifyPostObserversNewFileRequested(model);
            models.add(model);
        }
        for (File folder : folders) {

            List<File> folderInside = Helpers.FileAndFolderHelper.listFilesAndFilesSubDirectories(folder); // folderin içinde ki tüm filelear
            for (File files : folderInside) {

                String folderNames = Helpers.FileAndFolderHelper.listDirectory(files, folder.getParentFile().getName());
                FileItemModel model = new FileItemModel(files.getName(), 0, "00:00", "Waiting", files, folderNames);
                notifyPostObserversNewFileRequested(model);
                models.add(model);
            }

        }
        notifyThreadCompleteToFectchRequested(); // threde işi bitti
        return models;
    }

    public void sendFileToConnection() throws IOException {
        Thread senderThread = new Thread() {
            public void run() {
                while (isRunning == true) {
                    try {
                        FileItemModel model = fileQueue.take();

                        if (model == null) {
                            continue;
                        }

                        try {
                            if (!canSendOverConnection()) {
                                if (!isRunning) {
                                    continue;
                                }
                                fileQueue.put(model);
                                Thread.sleep(50);
                                continue;
                            }

                            notifyObserversFileProgressed(fileQueue.size());
                            String name = model.getFileName();
                            long length = model.getFile().length();
                            FileTransferModel transferModel;
                            if (model.getFolderList() != null) { // yaratılması gereken klasörleri varsa
                                transferModel = new FileTransferModel(name, length, model.getFolderList());
                            } else {
                                transferModel = new FileTransferModel(name, length);
                            }

                            String readedJson = gson.toJson(transferModel);
                            // Header and file data go out together; one flush at the end of the file.
                            dos.writeUTF(readedJson);
                            model.setTotalBytes(length);
                            model.setTransferredBytes(0);
                            model.setStatus(FileItemModel.Status.ACTIVE);
                            runTimerPost(model);
                            //notifyNewFileRequested(model);

                            notifySendingStatusChangeRequested(false);
                            try (FileInputStream fis = new FileInputStream(model.getFile())) {
                                byte[] buf = new byte[TRANSFER_BUFFER_SIZE];
                                long remaining = length; // never send more than the header announced
                                long totalRead = 0;
                                int lastPercent = -1;
                                int n;
                                while (remaining > 0
                                        && (n = fis.read(buf, 0, (int) Math.min(buf.length, remaining))) != -1) {
                                    bos.write(buf, 0, n);
                                    remaining -= n;
                                    totalRead += n;
                                    totalTransferedBytesInoneSecondSend += n;
                                    model.setTransferredBytes(totalRead);

                                    int percent = (int) (totalRead * 100 / length);
                                    if (percent != lastPercent) {
                                        notifyPostObserversPercentageChanged(model, percent);
                                        lastPercent = percent;
                                    }
                                }
                                if (remaining == 0 && lastPercent != 100) {
                                    notifyPostObserversPercentageChanged(model, 100);
                                }
                            }
                            dos.flush();
                            model.setTransferSpeed("Completed!");
                            model.setSpeedBytesPerSecond(0);
                            model.setStatus(FileItemModel.Status.DONE);
                            stopTimerPost();
                            totalTransferedBytesInoneSecondSend = 0;
                            notifySendingStatusChangeRequested(true);
                        } catch (IOException ex) {
                            if (model.getStatus() == FileItemModel.Status.ACTIVE) {
                                model.setStatus(FileItemModel.Status.FAILED);
                                model.setSpeedBytesPerSecond(0);
                                model.setTransferSpeed("Failed");
                                notifyPostObserversPercentageChanged(model, model.getPercentageOfLoadedFile() * 100);
                                stopTimerPost();
                            }
                            if (!isRunning || connectionClosedNotified) {
                                return;
                            }
                            Logger.getLogger(TcpConnections.class.getName()).log(Level.SEVERE, null, ex);
                            notifyConnectionCloseRequested();
                            return;
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return;
                    } catch (Exception ex) {
                        if (!isRunning || connectionClosedNotified) {
                            return;
                        }
                        notifyConnectionCloseRequested();
                    }
                }
            }
        };
        senderThread.setDaemon(true);
        senderThread.start();

    }

    public BlockingQueue<FileItemModel> getFileQueue() {
        return fileQueue;
    }

    public void waitFilesFromConnection() {
        if (!canReceiveOverConnection()) {
            return;
        }

        FileItemModel fileItem = null;
        try {

            String json = dis.readUTF();
//            notifyGetObserversNewFileRequested(fileItem); //notify

            FileTransferModel transferModel = gson.fromJson(json, FileTransferModel.class);

            fileItem = new FileItemModel(transferModel.getFileName(), 0, "00:00", "");
            fileItem.setTotalBytes(transferModel.getFileSize());
            fileItem.setStatus(FileItemModel.Status.ACTIVE);
            runTimerGet(fileItem);

            notifyGetObserversNewFileRequested(fileItem);
            File savedfile = resolveSaveFile(transferModel);
            if (savedfile != null) {

                long fileSize = transferModel.getFileSize();
                try (BufferedOutputStream out = new BufferedOutputStream(
                        new FileOutputStream(savedfile), TRANSFER_BUFFER_SIZE)) {
                    byte[] buf = new byte[TRANSFER_BUFFER_SIZE];
                    long remaining = fileSize;
                    long totalRead = 0;
                    int lastPercent = -1;
                    int n;
                    while (remaining > 0
                            && (n = dis.read(buf, 0, (int) Math.min(buf.length, remaining))) != -1) {
                        out.write(buf, 0, n);
                        remaining -= n;
                        totalRead += n;
                        totalTransferedBytesInoneSecondGet += n;
                        fileItem.setTransferredBytes(totalRead);

                        // Only touch the UI when the whole-number percentage changes.
                        int percent = (int) (totalRead * 100 / fileSize);
                        if (percent != lastPercent) {
                            notifyGetObserversPercentageChanged(fileItem, percent);
                            lastPercent = percent;
                        }
                    }
                    if (remaining == 0 && lastPercent != 100) {
                        notifyGetObserversPercentageChanged(fileItem, 100);
                    }
                }
                boolean complete = fileItem.getTransferredBytes() == fileItem.getTotalBytes();
                fileItem.setTransferSpeed(complete ? "Completed!" : "Failed");
                fileItem.setSpeedBytesPerSecond(0);
                fileItem.setStatus(complete ? FileItemModel.Status.DONE : FileItemModel.Status.FAILED);
                stopTimerGet();
                totalTransferedBytesInoneSecondGet = 0;
            }

//dis.close();}
        } catch (SocketException ex) {
            markReceiveFailed(fileItem);
            if (!isRunning || connectionClosedNotified) {
                return;
            }
            notifyConnectionCloseRequested();
        } catch (Exception ex) {
            markReceiveFailed(fileItem);
            if (!isRunning || connectionClosedNotified) {
                return;
            }

            Logger.getLogger(TcpConnections.class.getName()).log(Level.SEVERE, null, ex);
            notifyConnectionCloseRequested();
        }
    }
    //dis.close();

    /** Marks a file that was being received as failed and stops its speed timer. */
    private void markReceiveFailed(FileItemModel fileItem) {
        if (fileItem == null || fileItem.getStatus() != FileItemModel.Status.ACTIVE) {
            return;
        }
        fileItem.setStatus(FileItemModel.Status.FAILED);
        fileItem.setSpeedBytesPerSecond(0);
        fileItem.setTransferSpeed("Failed");
        notifyGetObserversPercentageChanged(fileItem, fileItem.getPercentageOfLoadedFile() * 100);
        stopTimerGet();
    }

    public void closeConnection() throws IOException {
        releaseConnection();
        isRunning = false;
    }

    public void releaseConnection() throws IOException {
        if (dos != null) {
            dos.close();
            dos = null;
        }
        if (bos != null) {
            bos.close();
            bos = null;
        }
        if (bis != null) {
            bis.close();
            bis = null;
        }
        if (dis != null) {
            dis.close();
            dis = null;
        }
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
        socket = null;
    }

    protected boolean canSendOverConnection() {
        return isRunning
                && dos != null
                && bos != null
                && socket != null
                && socket.isConnected()
                && !socket.isClosed();
    }

    protected boolean canReceiveOverConnection() {
        return isRunning
                && dis != null
                && socket != null
                && socket.isConnected()
                && !socket.isClosed();
    }

    public void hookObservers(ITcpIpObserver observer) {
        observers.add(observer);
    }

    public void unHookObservers(ITcpIpObserver observer) {
        observers.remove(observer);
    }

    protected void notifyGetObserversNewFileRequested(FileItemModel file) {
        for (ITcpIpObserver temp : observers) {
            temp.newGetFileRequested(file);
        }
    }

    protected void notifyGetObserversPercentageChanged(FileItemModel file, double pertange) {
        for (ITcpIpObserver temp : observers) {
            temp.percentageChangedGetRequested(file, pertange);
        }
    }

    protected void notifyPostObserversPercentageChanged(FileItemModel file, double pertange) {
        for (ITcpIpObserver temp : observers) {
            temp.percentageChangedPostRequested(file, pertange);
        }
    }

    protected void notifyObserversFileProgressed(int count) {
        for (ITcpIpObserver temp : observers) {
            temp.fileProgressedRequested(count);
        }
    }

    protected void notifyPostObserversNewFileRequested(FileItemModel file) {
        for (ITcpIpObserver temp : observers) {
            temp.newPostFileRequested(file);
        }
    }

    protected void notifyConnectionCloseRequested() {
        if (connectionClosedNotified) {
            return;
        }
        connectionClosedNotified = true;
        try {
            releaseConnection();
        } catch (IOException ex) {
            Logger.getLogger(TcpConnections.class.getName()).log(Level.SEVERE, null, ex);
        }
        for (ITcpIpObserver temp : observers) {
            temp.connectionFailedRequested();
        }
    }

    public void setSaveFolderPath(String saveFolderPath) {
        this.folderPath = saveFolderPath;
    }

    public void resetConnectionCloseState() {
        connectionClosedNotified = false;
    }

    public String getSaveFolderPath() {
        return folderPath;
    }

    public boolean hasActiveConnection() {
        return socket != null && socket.isConnected() && !socket.isClosed();
    }

    private volatile boolean connectionClosedNotified = false;

    protected void notifyServerConnectedRequested(String destinationIP) {
        for (int i = 0; i < observers.size(); i++) {
            observers.get(i).serverConnectedRequested(destinationIP);
        }
    }

    protected void notifyNewFileRequested(FileItemModel model) {
        for (int i = 0; i < observers.size(); i++) {
            observers.get(i).newGetFileRequested(model);
        }
    }

    protected void notifyThreadNeedTimeToFectchRequested() {
        for (int i = 0; i < observers.size(); i++) {
            observers.get(i).threadNeedTimeToFectch();
        }
    }

    protected void notifyThreadCompleteToFectchRequested() {
        for (int i = 0; i < observers.size(); i++) {
            observers.get(i).threadCompleteToFectch();
        }
    }

    protected void notifySendingStatusChangeRequested(boolean isReady) {
        for (int i = 0; i < observers.size(); i++) {
            observers.get(i).sendingStatusChange(isReady);
        }
    }

    private File resolveSaveFile(FileTransferModel transferModel) throws IOException {
        java.nio.file.Path basePath = Paths.get(folderPath);
        Files.createDirectories(basePath);
        if (transferModel.getFolders() != null && !transferModel.getFolders().isEmpty()) {
            String relativeFolders = transferModel.getFolders().replace('\\', '/');
            if (relativeFolders.startsWith("/")) {
                relativeFolders = relativeFolders.substring(1);
            }
            java.nio.file.Path targetDir = basePath.resolve(relativeFolders);
            Files.createDirectories(targetDir);
            return targetDir.resolve(transferModel.getFileName()).toFile();
        }
        return basePath.resolve(transferModel.getFileName()).toFile();
    }

    public AppSettings getSetting() {
        return setting;
    }

    public void setSetting(AppSettings setting) {
        this.setting = setting;
    }

    public int getPortNumber() {
        return portNumber;
    }

    public void setPortNumber(int portNumber) {
        this.portNumber = portNumber;
    }

    public void stopRunning() {
        isRunning = false;
    }

}

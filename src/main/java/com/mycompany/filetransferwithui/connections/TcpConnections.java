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
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketException;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.apache.commons.io.FileUtils;

/**
 *
 * @author Mustafa Erdem Köşk<erdemkosk@gmail.com>
 */
public class TcpConnections implements ITcpIp {

    /** Fallback chunk size, used only when the kernel copy is unavailable. */
    protected static final int TRANSFER_BUFFER_SIZE = 256 * 1024;

    /**
     * SO_SNDBUF / SO_RCVBUF. The in-flight window is capped by this; with the
     * ~64 KB default a 5 ms link tops out near 13 MB/s no matter how fast the
     * disks are. Must be set before connect/bind so window scaling is
     * negotiated during the handshake.
     */
    protected static final int SOCKET_BUFFER_SIZE = 4 * 1024 * 1024;

    /** Bytes handed to sendfile per call; also the send progress granularity. */
    protected static final long SEND_CHUNK_SIZE = 4L * 1024 * 1024;

    /** Direct buffer size on the receiving side; two of these are in flight. */
    protected static final int RECEIVE_CHUNK_SIZE = 1024 * 1024;

    protected long totalTransferedBytesInoneSecondSend = 0;
    protected long totalTransferedBytesInoneSecondGet = 0;
    protected int countSend = 0;
    protected int countGet = 0;
    protected long deltaTimeGet = 0;
    protected long deltaTimePost = 0;
    protected Thread thread;
    protected String threadName;
    protected Socket socket = null;
    protected SocketChannel channel = null;
    protected AppSettings setting;
    protected String folderPath;
    protected boolean isRunning = true;
    protected volatile boolean acceptingConnections = true;
    protected int portNumber;
    protected ArrayList<ITcpIpObserver> observers = new ArrayList<ITcpIpObserver>();
    protected BlockingQueue<FileItemModel> fileQueue;
    protected Gson gson = new Gson();

    /** One timer per connection instead of one per file. */
    private Timer speedTimer;
    private volatile FileItemModel sendingModel;
    private volatile FileItemModel receivingModel;

    /** Writes received chunks while the next one is still coming off the wire. */
    private ExecutorService diskWriter;

    /**
     * Starts the single speed timer for this connection. Creating a
     * {@code Timer} per file meant a thread spawned and torn down for every
     * file, which dominated the cost of transferring many small ones.
     */
    private synchronized void ensureSpeedTimer() {
        if (speedTimer != null) {
            return;
        }
        speedTimer = new Timer("TransferSpeedTimer", true);
        speedTimer.scheduleAtFixedRate(new TimerTask() {

            @Override
            public void run() {
                FileItemModel sending = sendingModel;
                if (sending != null) {
                    deltaTimePost++;
                    long transferSpeed = totalTransferedBytesInoneSecondSend;
                    totalTransferedBytesInoneSecondSend = 0;
                    publishSpeed(sending, transferSpeed, deltaTimePost);
                }

                FileItemModel receiving = receivingModel;
                if (receiving != null) {
                    deltaTimeGet++;
                    long transferSpeed = totalTransferedBytesInoneSecondGet;
                    totalTransferedBytesInoneSecondGet = 0;
                    publishSpeed(receiving, transferSpeed, deltaTimeGet);
                }
            }
        }, 1000, 1000);
    }

    private void publishSpeed(FileItemModel model, long bytesPerSecond, long elapsedSeconds) {
        model.setSpeedBytesPerSecond(bytesPerSecond);
        model.setTime(Helpers.NumericHelper.convertSecondsToHMmSs(elapsedSeconds));
        model.setTransferSpeed(FileUtils.byteCountToDisplaySize(bytesPerSecond).toLowerCase(Locale.ENGLISH) + "/s");
    }

    private synchronized void stopSpeedTimer() {
        if (speedTimer != null) {
            speedTimer.cancel();
            speedTimer = null;
        }
    }

    protected void runTimerGet(FileItemModel model) {
        deltaTimeGet = 0;
        totalTransferedBytesInoneSecondGet = 0;
        receivingModel = model;
        ensureSpeedTimer();
    }

    protected void stopTimerGet() {
        receivingModel = null;
        deltaTimeGet = 0;
    }

    protected void runTimerPost(FileItemModel model) {
        deltaTimePost = 0;
        totalTransferedBytesInoneSecondSend = 0;
        sendingModel = model;
        ensureSpeedTimer();
    }

    protected void stopTimerPost() {
        sendingModel = null;
        deltaTimePost = 0;
    }

    /**
     * Applies the options that have to be in place before the TCP handshake,
     * so the peers negotiate a window large enough to keep the link busy.
     */
    protected static void tuneBeforeConnect(SocketChannel socketChannel) {
        setOptionQuietly(socketChannel, StandardSocketOptions.SO_RCVBUF, SOCKET_BUFFER_SIZE);
        setOptionQuietly(socketChannel, StandardSocketOptions.SO_SNDBUF, SOCKET_BUFFER_SIZE);
    }

    /** Same, for the listening socket: accepted sockets inherit SO_RCVBUF from it. */
    protected static void tuneBeforeBind(ServerSocketChannel serverChannel) {
        try {
            serverChannel.setOption(StandardSocketOptions.SO_REUSEADDR, true);
            serverChannel.setOption(StandardSocketOptions.SO_RCVBUF, SOCKET_BUFFER_SIZE);
        } catch (IOException | UnsupportedOperationException | IllegalArgumentException ex) {
            Logger.getLogger(TcpConnections.class.getName())
                    .log(Level.FINE, "Could not size the listening socket buffer", ex);
        }
    }

    protected static void tuneAfterConnect(SocketChannel socketChannel) {
        // Headers are small and are followed immediately by file data; waiting
        // for Nagle to coalesce them only adds latency between files.
        setOptionQuietly(socketChannel, StandardSocketOptions.TCP_NODELAY, true);
        setOptionQuietly(socketChannel, StandardSocketOptions.SO_SNDBUF, SOCKET_BUFFER_SIZE);
    }

    private static <T> void setOptionQuietly(SocketChannel socketChannel,
            java.net.SocketOption<T> option, T value) {
        try {
            socketChannel.setOption(option, value);
        } catch (IOException | UnsupportedOperationException | IllegalArgumentException ex) {
            Logger.getLogger(TcpConnections.class.getName())
                    .log(Level.FINE, "Could not set socket option " + option.name(), ex);
        }
    }

    /** Binds this connection to a connected channel. */
    protected void attachChannel(SocketChannel socketChannel) throws IOException {
        this.channel = socketChannel;
        this.socket = socketChannel.socket();
    }

    /**
     * Writes a header: two big-endian length bytes then modified UTF-8, the
     * wire format of {@link DataOutputStream#writeUTF}.
     *
     * <p>The bytes are laid out in memory first and then written to the channel
     * directly. Going through {@link java.nio.channels.Channels#newOutputStream}
     * instead would deadlock the connection: on a {@code SelectableChannel} both
     * of its streams synchronise on {@code blockingLock()}, so the thread parked
     * in a blocking header read holds the monitor that the sender needs, and no
     * side can ever write while it is waiting to receive. A channel's own read
     * and write locks are separate, so direct I/O is free of that.</p>
     */
    protected void writeHeader(String json) throws IOException {
        SocketChannel out = channel;
        if (out == null) {
            throw new IOException("Connection is closed");
        }

        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        try (DataOutputStream encoder = new DataOutputStream(framed)) {
            encoder.writeUTF(json);
        }

        ByteBuffer header = ByteBuffer.wrap(framed.toByteArray());
        while (header.hasRemaining()) {
            if (out.write(header) <= 0) {
                throw new IOException("Header write made no progress");
            }
        }
    }

    /** Reads one header written by {@link #writeHeader(String)}. */
    protected String readHeader() throws IOException {
        SocketChannel in = channel;
        if (in == null) {
            throw new IOException("Connection is closed");
        }

        ByteBuffer length = readFullyFromChannel(in, 2);
        int utfLength = ((length.get(0) & 0xFF) << 8) | (length.get(1) & 0xFF);

        ByteBuffer body = readFullyFromChannel(in, utfLength);
        byte[] framed = new byte[utfLength + 2];
        framed[0] = length.get(0);
        framed[1] = length.get(1);
        body.get(framed, 2, utfLength);

        try (DataInputStream decoder = new DataInputStream(new ByteArrayInputStream(framed))) {
            return decoder.readUTF();
        }
    }

    private static ByteBuffer readFullyFromChannel(SocketChannel in, int count) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(count);
        while (buffer.hasRemaining()) {
            if (in.read(buffer) < 0) {
                throw new EOFException("Peer closed the connection while sending a header");
            }
        }
        buffer.flip();
        return buffer;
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
                        // Nothing is taken off the queue until this connection
                        // can actually send it. Taking first and putting the
                        // item back let an idle connection that shares the
                        // queue keep pulling items away from the connected one
                        // (peer mode keeps a client and a server on a single
                        // queue), so files sat on "Waiting" instead of going
                        // out.
                        if (!canSendOverConnection()) {
                            Thread.sleep(50);
                            continue;
                        }

                        FileItemModel model = fileQueue.poll(200, TimeUnit.MILLISECONDS);

                        if (model == null) {
                            continue;
                        }

                        try {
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
                            // The header is the only thing that goes through the
                            // stream; the body is copied by the kernel right after it.
                            writeHeader(readedJson);
                            model.setTotalBytes(length);
                            model.setTransferredBytes(0);
                            model.setStatus(FileItemModel.Status.ACTIVE);
                            runTimerPost(model);
                            //notifyNewFileRequested(model);

                            notifySendingStatusChangeRequested(false);
                            long sent = sendFileBody(model, length);
                            if (sent != length) {
                                throw new IOException("Sent " + sent + " of " + length
                                        + " bytes for " + name);
                            }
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

    /**
     * Streams the file body straight from the page cache to the socket with
     * {@link FileChannel#transferTo}, so the bytes never pass through the JVM
     * heap and the kernel overlaps the disk read with the socket write. Falls
     * back to a direct-buffer copy if the platform will not make progress with
     * the kernel copy.
     */
    private long sendFileBody(FileItemModel model, long length) throws IOException {
        SocketChannel out = channel;
        if (out == null) {
            throw new IOException("Connection is closed");
        }

        try (FileInputStream fis = new FileInputStream(model.getFile())) {
            FileChannel fileChannel = fis.getChannel();
            long position = 0;
            int lastPercent = -1;
            boolean kernelCopy = true;
            ByteBuffer fallback = null;

            while (position < length) {
                long remaining = length - position; // never send more than the header announced
                long written;

                if (kernelCopy) {
                    written = fileChannel.transferTo(position, Math.min(SEND_CHUNK_SIZE, remaining), out);
                    if (written <= 0) {
                        kernelCopy = false;
                        continue;
                    }
                } else {
                    if (fallback == null) {
                        fallback = ByteBuffer.allocateDirect(TRANSFER_BUFFER_SIZE);
                    }
                    fallback.clear();
                    fallback.limit((int) Math.min(fallback.capacity(), remaining));
                    if (fileChannel.read(fallback, position) <= 0) {
                        break;
                    }
                    fallback.flip();
                    written = 0;
                    while (fallback.hasRemaining()) {
                        written += out.write(fallback);
                    }
                }

                position += written;
                totalTransferedBytesInoneSecondSend += written;
                model.setTransferredBytes(position);

                int percent = (int) (position * 100 / length);
                if (percent != lastPercent) {
                    notifyPostObserversPercentageChanged(model, percent);
                    lastPercent = percent;
                }
            }

            if (position == length && lastPercent != 100) {
                notifyPostObserversPercentageChanged(model, 100);
            }
            return position;
        }
    }

    /**
     * Reads the file body into direct buffers and hands each one to the disk
     * writer thread, so the next chunk comes off the wire while the previous
     * one is still being written. Two buffers alternate, so memory stays flat.
     */
    private long receiveFileBody(File target, long fileSize, FileItemModel fileItem) throws IOException {
        SocketChannel in = channel;
        if (in == null) {
            throw new IOException("Connection is closed");
        }

        try (FileChannel out = FileChannel.open(target.toPath(),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {

            ByteBuffer[] buffers = {
                ByteBuffer.allocateDirect(RECEIVE_CHUNK_SIZE),
                ByteBuffer.allocateDirect(RECEIVE_CHUNK_SIZE)
            };
            Future<?>[] pendingWrites = new Future<?>[buffers.length];
            long received = 0;
            int slot = 0;
            int lastPercent = -1;

            try {
                while (received < fileSize) {
                    awaitWrite(pendingWrites[slot]);
                    pendingWrites[slot] = null;

                    final ByteBuffer buffer = buffers[slot];
                    buffer.clear();
                    buffer.limit((int) Math.min(buffer.capacity(), fileSize - received));

                    int read = in.read(buffer);
                    if (read < 0) {
                        break; // peer closed mid-file
                    }
                    if (read == 0) {
                        continue;
                    }
                    buffer.flip();

                    final long writeAt = received;
                    received += read;
                    totalTransferedBytesInoneSecondGet += read;

                    Callable<Void> write = () -> writeFully(out, buffer, writeAt);
                    pendingWrites[slot] = diskWriter().submit(write);
                    slot = (slot + 1) % buffers.length;

                    fileItem.setTransferredBytes(received);

                    // Only touch the UI when the whole-number percentage changes.
                    int percent = (int) (received * 100 / fileSize);
                    if (percent != lastPercent) {
                        notifyGetObserversPercentageChanged(fileItem, percent);
                        lastPercent = percent;
                    }
                }
            } finally {
                IOException writeFailure = null;
                for (Future<?> pending : pendingWrites) {
                    try {
                        awaitWrite(pending);
                    } catch (IOException ex) {
                        writeFailure = ex;
                    }
                }
                if (writeFailure != null) {
                    throw writeFailure;
                }
            }

            if (received == fileSize && lastPercent != 100) {
                notifyGetObserversPercentageChanged(fileItem, 100);
            }
            return received;
        }
    }

    private static Void writeFully(FileChannel out, ByteBuffer buffer, long position) throws IOException {
        long at = position;
        while (buffer.hasRemaining()) {
            int written = out.write(buffer, at);
            if (written <= 0) {
                throw new IOException("Disk write made no progress at " + at);
            }
            at += written;
        }
        return null;
    }

    private void awaitWrite(Future<?> pending) throws IOException {
        if (pending == null) {
            return;
        }
        try {
            pending.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while writing to disk", ex);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof IOException) {
                throw (IOException) cause;
            }
            throw new IOException(cause);
        }
    }

    private synchronized ExecutorService diskWriter() {
        if (diskWriter == null || diskWriter.isShutdown()) {
            diskWriter = Executors.newSingleThreadExecutor(runnable -> {
                Thread worker = new Thread(runnable, "TransferDiskWriter");
                worker.setDaemon(true);
                return worker;
            });
        }
        return diskWriter;
    }

    private synchronized void stopDiskWriter() {
        if (diskWriter != null) {
            diskWriter.shutdown();
            diskWriter = null;
        }
    }

    public BlockingQueue<FileItemModel> getFileQueue() {
        return fileQueue;
    }

    public void waitFilesFromConnection() {
        if (!canReceiveOverConnection()) {
            // The callers loop on this method, so returning straight away
            // while no connection is attached spun a core at 100%.
            try {
                Thread.sleep(50);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return;
        }

        FileItemModel fileItem = null;
        try {

            String json = readHeader();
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
                receiveFileBody(savedfile, fileSize, fileItem);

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
        stopSpeedTimer();
        stopDiskWriter();
        if (channel != null && channel.isOpen()) {
            channel.close();
        }
        channel = null;
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
        socket = null;
    }

    protected boolean canSendOverConnection() {
        return isRunning
                && channel != null
                && channel.isOpen()
                && channel.isConnected();
    }

    protected boolean canReceiveOverConnection() {
        return isRunning
                && channel != null
                && channel.isOpen()
                && channel.isConnected();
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
        // Asked of the channel, not of the Socket adaptor behind it: the
        // adaptor only mirrors the channel, so one source of truth is enough.
        return channel != null && channel.isOpen() && channel.isConnected();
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

/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package com.mycompany.filetransferwithui.models;

import java.io.File;

/**
 *
 * @author mek
 */
public class FileItemModel {

    /** Where a file is in its transfer. */
    public enum Status {
        WAITING, ACTIVE, DONE, FAILED
    }

    private String fileName;
    private double percentageOfLoadedFile;
    private String time;
    private String transferSpeed;
    private File file;
    private String folderList;

    // Written by the transfer threads, read by the UI thread.
    private volatile long totalBytes;
    private volatile long transferredBytes;
    private volatile long speedBytesPerSecond;
    private volatile Status status = Status.WAITING;

    public String getFolderList() {
        return folderList;
    }

    public void setFolderList(String folderList) {
        this.folderList = folderList;
    }

    public File getFile() {
        return file;
    }

    public void setFile(File file) {
        this.file = file;
    }

    public String getTransferSpeed() {
        return transferSpeed;
    }

    public void setTransferSpeed(String transferSpeed) {
        this.transferSpeed = transferSpeed;
    }

    public String getTime() {
        return time;
    }

    public void setTime(String time) {
        this.time = time;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public double getPercentageOfLoadedFile() {
        return percentageOfLoadedFile;
    }

    public void setPercentageOfLoadedFile(double percentageOfLoadedFile) {
        this.percentageOfLoadedFile = percentageOfLoadedFile;
    }

    public long getTotalBytes() {
        return totalBytes;
    }

    public void setTotalBytes(long totalBytes) {
        this.totalBytes = totalBytes;
    }

    public long getTransferredBytes() {
        return transferredBytes;
    }

    public void setTransferredBytes(long transferredBytes) {
        this.transferredBytes = transferredBytes;
    }

    public long getSpeedBytesPerSecond() {
        return speedBytesPerSecond;
    }

    public void setSpeedBytesPerSecond(long speedBytesPerSecond) {
        this.speedBytesPerSecond = speedBytesPerSecond;
    }

    public Status getStatus() {
        return status;
    }

    public void setStatus(Status status) {
        this.status = status;
    }

    public FileItemModel(String fileName, double percentageOfLoadedFile, String time, String transferSpeed) {
        this.fileName = fileName;
        this.percentageOfLoadedFile = percentageOfLoadedFile;
        this.time = time;
        this.transferSpeed = transferSpeed;
    }

    public FileItemModel(String fileName, double percentageOfLoadedFile, String time, String transferSpeed, File file) {
        this(fileName, percentageOfLoadedFile, time, transferSpeed);
        this.file = file;
        this.totalBytes = file != null ? file.length() : 0;
    }

    public FileItemModel(String fileName, double percentageOfLoadedFile, String time, String transferSpeed, File file, String folderList) {
        this(fileName, percentageOfLoadedFile, time, transferSpeed, file);
        this.folderList = folderList;
    }

}

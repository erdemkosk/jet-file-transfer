/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package com.mycompany.filetransferwithui.interfaces;

import com.mycompany.filetransferwithui.models.ServerInformation;
import java.io.File;
import java.util.List;

/**
 *
 * @author mek
 */
public interface IMainUIObserver {

    public void connectServerRequested(ServerInformation inform);

    public void newFilesTakenRequested(List<File> selectedFiles);

    public void ExitRequested();

    /**
     * The user switched the phone upload server on or off. Default so the
     * controllers that have no web server stay as they are.
     */
    default void phoneTransferToggleRequested(boolean enabled) {
    }

    /** Offers files for the phone to download. */
    default void shareFilesToPhoneRequested(List<File> files) {
    }

    /** Leaves the phone panel and shows the device list again. */
    default void backToDevicesRequested() {
    }

}

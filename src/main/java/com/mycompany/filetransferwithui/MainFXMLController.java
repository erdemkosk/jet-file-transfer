/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package com.mycompany.filetransferwithui;

import com.jfoenix.controls.JFXButton;
import com.jfoenix.controls.JFXComboBox;
import com.jfoenix.controls.JFXDrawer;
import com.jfoenix.controls.JFXHamburger;
import com.jfoenix.controls.JFXSnackbar;
import com.jfoenix.controls.JFXSnackbarLayout;
import com.jfoenix.transitions.hamburger.HamburgerSlideCloseTransition;
import com.github.plushaze.traynotification.animations.Animations;
import com.github.plushaze.traynotification.notification.TrayNotification;
import com.mycompany.filetransferwithui.enums.TcpIpType;
import com.mycompany.filetransferwithui.helpers.Helpers;
import com.mycompany.filetransferwithui.helpers.QrCodeHelper;
import com.mycompany.filetransferwithui.interfaces.IMainUIObserver;
import com.mycompany.filetransferwithui.models.AppSettings;
import com.mycompany.filetransferwithui.models.FileItemModel;
import com.mycompany.filetransferwithui.models.FileListViewCell;
import com.mycompany.filetransferwithui.models.ServerInformation;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.ResourceBundle;
import java.util.logging.Level;
import java.util.logging.Logger;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.image.ImageView;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.AnchorPane;
import javafx.scene.layout.Region;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.RotateTransition;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.event.EventHandler;
import javafx.fxml.FXMLLoader;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.input.DragEvent;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.paint.Paint;
import javafx.util.Duration;

/**
 *
 * @author mek
 */
public class MainFXMLController implements Initializable {

    private AppSettings appSettings;
    private ArrayList<IMainUIObserver> observers = new ArrayList<IMainUIObserver>();
    private ObservableList<ServerInformation> serverObservableList = FXCollections.observableArrayList();
    private List<File> selectedFiles;
    @FXML
    private ImageView btn_user, btn_exit, btn_min, btn_download, btn_upload, btn_app, btn_app_s, btn_phone;
    @FXML
    private ImageView imgQr;
    @FXML
    private ProgressBar progress;
    @FXML
    private Button btnAutoLogin, btnManuelLogin;
    @FXML
    private JFXHamburger hamburger;
    @FXML
    private TextField textIP, textPort;
    @FXML
    private JFXSnackbar snackBar, connectionSnackbar;

    @FXML
    private JFXDrawer drawer;
    @FXML
    private JFXComboBox<ServerInformation> serverCombo;
    @FXML
    private AnchorPane h_settings, h_user, h_download, h_login, h_upload, h_connectwait, h_phone;
    @FXML
    private Label lblPhoneUrl, lblPhoneHint, lblPhoneStatus, lblPhoneShared;
    @FXML
    private JFXButton btnPhoneToggle, btnPhoneBack, btnPhoneShare;
    @FXML
    private ListView<FileItemModel> listViewComing;
    private ObservableList<FileItemModel> fileObservableComeList;
    @FXML
    private ListView<FileItemModel> listViewSending;
    private ObservableList<FileItemModel> fileObservableSendList;
    @FXML
    private Label sendSummaryLabel, receiveSummaryLabel;
    @FXML
    private ProgressBar sendSummaryBar, receiveSummaryBar;
    @FXML
    private Label lbl_version;
    private Timeline summaryTimeline;
    private boolean sendWasActive, receiveWasActive;
    private boolean phoneTransferOn;
    Tooltip tip = new Tooltip();
    private ImageView btn_selected;
    private boolean isReadyForAnimation = true;
    private NotificationFXMLController notificationController;

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        if (lbl_version != null) {
            String version = getClass().getPackage().getImplementationVersion();
            if (version != null && !version.isEmpty()) {
                lbl_version.setText("v" + version);
            }
        }
    }

    public void seedItemsForConnectionType(TcpIpType type) {
        switch (type) {
            case FileServer:
                h_login.setVisible(false);
                h_connectwait.setVisible(true);
                //progress.startFullDrag();
                progress.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
                // btn_settings.setDisable(true);
                btn_download.setDisable(true);
                btn_upload.setDisable(true);
                btn_user.setDisable(true);
                readForShowIpAndPassword();
                break;
            case FileClient:
                h_login.setVisible(true);

                break;

        }
        //seed();
        seedVariables(appSettings);
    }

    private void seedVariables(final AppSettings appSettings) {
        Platform.runLater(
                () -> {
                    serverCombo.setItems(serverObservableList);
                    tip.setStyle("-fx-font: normal bold 12 Langdon; "
                            + "-fx-base: #AE3522; "
                            + "-fx-text-fill: orange;");
                    fileObservableComeList = FXCollections.observableArrayList();

                    listViewComing.setItems(fileObservableComeList);
                    listViewComing.setCellFactory(fileListComing -> new FileListViewCell());

                    fileObservableSendList = FXCollections.observableArrayList();

                    listViewSending.setItems(fileObservableSendList);
                    listViewSending.setCellFactory(fileListSend -> new FileListViewCell());

                    // Twice a second: refresh the overall summaries and the live speed/ETA in the rows.
                    summaryTimeline = new Timeline(new KeyFrame(Duration.millis(500), e -> refreshTransferSummaries()));
                    summaryTimeline.setCycleCount(Animation.INDEFINITE);
                    summaryTimeline.play();
                    //listView.setStyle(".table-row-cell:filled:selected,.table-row-cell:filled > .table-cell:selected {-fx-background: red;}");
                    h_upload.setOnDragOver(new EventHandler<DragEvent>() {
                        @Override
                        public void handle(DragEvent event) {
                            Dragboard db = event.getDragboard();

                            if (db.hasFiles()) {
                                event.acceptTransferModes(TransferMode.COPY);
                            } else {
                                event.consume();
                            }

                        }
                    });
                    h_upload.setOnDragDropped(new EventHandler<DragEvent>() {
                        @Override
                        public void handle(DragEvent event) {
                            Dragboard db = event.getDragboard();
                            List<File> files = event.getDragboard().getFiles();
                            boolean success = false;
                            if (db.hasFiles()) {

                                success = true;

                                selectedFiles = files;
                                notifyObserverForSelectedFiles(selectedFiles);
                            }
                            event.setDropCompleted(success);
                            event.consume();
                        }
                    });

                    listViewComing.addEventFilter(MouseEvent.MOUSE_PRESSED, new EventHandler<MouseEvent>() {

                        @Override
                        public void handle(MouseEvent event) {

                            event.consume();
                        }
                    });
                    listViewSending.addEventFilter(MouseEvent.MOUSE_PRESSED, new EventHandler<MouseEvent>() {

                        @Override
                        public void handle(MouseEvent event) {

                            event.consume();
                        }
                    });
                    snackBar = new JFXSnackbar(h_upload);

                    Scene scene = (Scene) h_upload.getScene();
                    String css = this.getClass().getResource("/styles/snack.css").toExternalForm();
                    scene.getStylesheets().add(css);
                    try {

                        FXMLLoader loader = new FXMLLoader(getClass().getResource("/fxml/NotificationFXML.fxml"));
                        AnchorPane pane = loader.load();

                        drawer.setSidePane(pane);
                        notificationController = (NotificationFXMLController) loader.getController();
                        notificationController.setAppSettings(appSettings);
                    } catch (IOException ex) {
                        Logger.getLogger(MainFXMLController.class.getName()).log(Level.SEVERE, null, ex);
                    }
                    HamburgerSlideCloseTransition transition = new HamburgerSlideCloseTransition(hamburger);
                    transition.setRate(-1);
                    hamburger.addEventHandler(MouseEvent.MOUSE_CLICKED, (e) -> {
                        transition.setRate(transition.getRate() * -1);
                        transition.play();
                        if (drawer.isOpened()) {
                            drawer.close();
                        } else {
                            drawer.open();
                        }
                    });
                    transition.setRate(transition.getRate() * -1);
                    transition.play();
                    if (drawer.isOpened()) {
                        drawer.close();
                    } else {
                        drawer.open();
                    }

                }
        );

    }

    @FXML
    private void handleInsideButtons(MouseEvent event) {

        if (event.getSource() == btnAutoLogin) {
            ServerInformation selected = serverCombo.getSelectionModel().getSelectedItem();
            selected.setServerIP(selected.getServerIP().substring(1));

            if (selected != null) {
                notifyConnectServer(selected);

            } else {
                //alert
                Alert alert = new Alert(Alert.AlertType.ERROR, "You have to select at least one item... ", ButtonType.OK);
                alert.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
                alert.show();
            }
        } else if (event.getSource() == btnManuelLogin) {
            ServerInformation selected = new ServerInformation(textIP.getText(), Integer.parseInt(textPort.getText()));
            notifyConnectServer(selected);

        } else if (event.getSource() == btnPhoneToggle) {
            boolean turningOn = !phoneTransferOn;
            lblPhoneStatus.setText(turningOn ? "Starting..." : "Stopping...");
            btnPhoneToggle.setDisable(true);
            notifyPhoneTransferToggle(turningOn);

        } else if (event.getSource() == btnPhoneShare) {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Files to offer to the phone");
            List<File> picked = chooser.showOpenMultipleDialog(
                    btnPhoneShare.getScene().getWindow());
            if (picked != null && !picked.isEmpty()) {
                notifyShareFilesToPhone(picked);
            }

        } else if (event.getSource() == btnPhoneBack) {
            // The phone panel is a dead end otherwise: it takes the place of
            // the device list and nothing ever brought that back.
            btnPhoneBack.setDisable(true);
            lblPhoneStatus.setText("Going back...");
            notifyBackToDevices();
        }
    }

    private void notifyShareFilesToPhone(List<File> files) {
        for (IMainUIObserver observer : observers) {
            observer.shareFilesToPhoneRequested(files);
        }
    }

    /** Says what the phone can pick up, so the panel is not a black box. */
    public void phoneFilesShared(int count) {
        Platform.runLater(() -> lblPhoneShared.setText(count == 0
                ? "" : count + (count == 1 ? " file is" : " files are")
                + " waiting for the phone"));
    }

    private void notifyBackToDevices() {
        for (IMainUIObserver observer : observers) {
            observer.backToDevicesRequested();
        }
    }

    private void notifyPhoneTransferToggle(boolean enabled) {
        for (IMainUIObserver observer : observers) {
            observer.phoneTransferToggleRequested(enabled);
        }
    }

    /** Opens the window straight on the phone panel, with no peer connected. */
    public void showPhonePanel() {
        Platform.runLater(() -> {
            h_login.setVisible(false);
            h_connectwait.setVisible(false);
            btn_selected = btn_phone;
            selectTopBarButton(btn_phone, h_phone);
        });
    }

    /** Called back once the server is listening: shows the QR and the address. */
    public void phoneTransferStarted(String url, String saveFolder) {
        Platform.runLater(() -> {
            phoneTransferOn = true;
            btnPhoneToggle.setDisable(false);
            btnPhoneToggle.setText("Stop");
            btnPhoneShare.setDisable(false);
            lblPhoneUrl.setText(url);
            // Naming the folder matters: it is not always the one in Settings.
            lblPhoneStatus.setText(saveFolder == null
                    ? "On" : "Saving to " + saveFolder);

            Image qr = null;
            try {
                qr = QrCodeHelper.create(url, 300);
            } catch (LinkageError ex) {
                // zxing missing from the build. The address above is still all
                // the phone needs, so the panel degrades instead of dying.
                Logger.getLogger(MainFXMLController.class.getName())
                        .log(Level.SEVERE, "QR support is not in this build", ex);
            }
            imgQr.setImage(qr);
            lblPhoneHint.setText(qr == null
                    // The address above is still all the phone needs.
                    ? "Type the address into your phone's browser. The phone has to be on the same Wi-Fi."
                    : "Scan the code with your phone camera, or type the address into its browser. "
                    + "The phone has to be on the same Wi-Fi.");
        });
    }

    public void phoneTransferStopped() {
        Platform.runLater(() -> {
            phoneTransferOn = false;
            btnPhoneToggle.setDisable(false);
            btnPhoneToggle.setText("Start");
            lblPhoneUrl.setText("");
            lblPhoneStatus.setText("Off");
            lblPhoneShared.setText("");
            btnPhoneShare.setDisable(true);
            imgQr.setImage(null);
        });
    }

    public void phoneTransferFailed(String message) {
        Platform.runLater(() -> {
            phoneTransferOn = false;
            btnPhoneToggle.setDisable(false);
            btnPhoneToggle.setText("Start");
            lblPhoneUrl.setText("");
            lblPhoneStatus.setText(message);
            lblPhoneShared.setText("");
            btnPhoneShare.setDisable(true);
            imgQr.setImage(null);
        });
    }

    @FXML
    private void handleButtonAction(MouseEvent event) {
        btn_selected = (ImageView) event.getTarget();
        if (event.getTarget() == btn_user) {
            selectTopBarButton(btn_user, h_user);
        } else if (event.getTarget() == btn_exit) {
            selectTopBarButton(btn_exit, null);
            notifyObserverForExit();

        } else if (event.getTarget() == btn_min) {
            Stage stage = (Stage) ((ImageView) event.getSource()).getScene().getWindow();
            stage.setIconified(true);

        } else if (event.getTarget() == btn_download) {
            selectTopBarButton(btn_download, h_download);
        } else if (event.getTarget() == btn_phone) {
            selectTopBarButton(btn_phone, h_phone);
        } else if (event.getTarget() == btn_upload) {
            selectTopBarButton(btn_upload, h_upload);
            snackBar.enqueue(new JFXSnackbar.SnackbarEvent(
                    new JFXSnackbarLayout("      Drag and drop file(s) or folder(s)      "),
                    Duration.millis(3000)));
        }

    }

    /**
     * Lights up one top bar button and shows the pane that belongs to it. The
     * branches used to spell every other button out one by one, which meant a
     * new button had to be added to each of them.
     */
    private void selectTopBarButton(ImageView active, AnchorPane pane) {
        ImageView[] buttons = {btn_user, btn_exit, btn_min, btn_download, btn_upload, btn_phone};
        for (ImageView button : buttons) {
            if (button != null) {
                button.setOpacity(button == active ? 0.7 : 0.5);
            }
        }

        AnchorPane[] panes = {h_user, h_settings, h_download, h_upload, h_phone};
        for (AnchorPane candidate : panes) {
            if (candidate != null) {
                candidate.setVisible(candidate == pane);
            }
        }
    }

    public void setAppSettings(AppSettings appSettings) {
        this.appSettings = appSettings;
    }

    public void hookClientObserver(IMainUIObserver client) {
        observers.add(client);
    }

    public void unHookClientObserver(IMainUIObserver client) {
        observers.remove(client);
    }

    private void notifyConnectServer(ServerInformation inform) {

        observers.forEach((temp) -> {
            temp.connectServerRequested(inform);
        });
    }

    public void addServerToComboBox(ServerInformation information) {

        Platform.runLater(
                () -> {
                    serverObservableList.add(0, information);
                    serverCombo.getSelectionModel().select(information);
                }
        );

        // serverCombo.getSelectionModel().select(0);
    }

    public void serverConnectedSuccess() {
        h_login.setVisible(false);
    }

    public void serverConnectedFailed() {
        Alert alert = new Alert(Alert.AlertType.ERROR, "Connection Error ", ButtonType.OK);
        alert.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
        alert.show();
    }

    private void notifyObserverForSelectedFiles(List<File> selectedFiles) {
        if (selectedFiles.size() > 0) {
            runAnimation();
        }

        for (IMainUIObserver temp : observers) {
            temp.newFilesTakenRequested(selectedFiles);
        }
    }

    private void notifyObserverForExit() {
        if (summaryTimeline != null) {
            summaryTimeline.stop();
        }
        for (IMainUIObserver temp : observers) {
            temp.ExitRequested();
        }
    }

    public void postNewFileRequested(FileItemModel model) {

        Platform.runLater(
                () -> {
                    fileObservableSendList.add(0, model);
                }
        );

    }

    public void postPertangeChangeRequested(FileItemModel model, double value) {

        Platform.runLater(
                () -> {
                    model.setPercentageOfLoadedFile(value);
                    listViewSending.refresh();
                }
        );

    }

    public void getNewFileRequested(FileItemModel model) {
        runAnimation();
        Platform.runLater(
                () -> {

                    fileObservableComeList.add(0, model);
                    //(model.getFileName() + " receiving file!");
                }
        );

    }

    public void getPertangeChangeRequested(FileItemModel model, double value) {
        Platform.runLater(
                () -> {
                    model.setPercentageOfLoadedFile(value);
                    listViewComing.refresh();
                }
        );

    }

    /** Totals over one list, gathered on the FX thread. */
    private static final class TransferTotals {

        int files;
        int doneFiles;
        int failedFiles;
        boolean active;
        long totalBytes;
        long doneBytes;
        long speed;

        static TransferTotals of(List<FileItemModel> items) {
            TransferTotals t = new TransferTotals();
            for (FileItemModel item : items) {
                t.files++;
                t.totalBytes += item.getTotalBytes();
                switch (item.getStatus()) {
                    case DONE:
                        t.doneFiles++;
                        t.doneBytes += item.getTotalBytes();
                        break;
                    case ACTIVE:
                        t.active = true;
                        t.doneBytes += item.getTransferredBytes();
                        t.speed += item.getSpeedBytesPerSecond();
                        break;
                    case FAILED:
                        t.failedFiles++;
                        t.doneBytes += item.getTransferredBytes();
                        break;
                    default:
                        break;
                }
            }
            return t;
        }

        String failedSuffix() {
            return failedFiles > 0 ? " \u00b7 " + failedFiles + " failed" : "";
        }
    }

    private void refreshTransferSummaries() {
        if (fileObservableSendList == null || fileObservableComeList == null) {
            return;
        }

        TransferTotals send = TransferTotals.of(fileObservableSendList);
        if (send.files == 0) {
            sendSummaryLabel.setText("Drop files or folders here to send");
            sendSummaryBar.setVisible(false);
        } else {
            boolean sending = send.doneFiles + send.failedFiles < send.files;
            String text;
            if (sending) {
                text = "Sending " + send.doneFiles + " / " + send.files + " files \u00b7 "
                        + Helpers.NumericHelper.formatBytes(send.doneBytes) + " / "
                        + Helpers.NumericHelper.formatBytes(send.totalBytes);
                if (send.speed > 0) {
                    text += " \u00b7 " + FileListViewCell.speedText(send.speed, send.totalBytes - send.doneBytes);
                }
            } else {
                text = "Sent " + send.doneFiles + " files \u00b7 " + Helpers.NumericHelper.formatBytes(send.doneBytes);
            }
            sendSummaryLabel.setText(text + send.failedSuffix());
            sendSummaryBar.setVisible(true);
            sendSummaryBar.setProgress(send.totalBytes > 0 ? (double) send.doneBytes / send.totalBytes
                    : (double) send.doneFiles / send.files);
        }

        // The receiver only learns about a file when it starts, so there is no overall total to aim for.
        TransferTotals get = TransferTotals.of(fileObservableComeList);
        if (get.files == 0) {
            receiveSummaryLabel.setText("No files received yet");
            receiveSummaryBar.setVisible(false);
        } else {
            String text;
            if (get.active) {
                text = "Receiving \u00b7 " + get.doneFiles + " files \u00b7 "
                        + Helpers.NumericHelper.formatBytes(get.doneBytes);
                if (get.speed > 0) {
                    text += " \u00b7 " + Helpers.NumericHelper.formatBytes(get.speed) + "/s";
                }
            } else {
                text = "Received " + get.doneFiles + " files \u00b7 " + Helpers.NumericHelper.formatBytes(get.doneBytes);
            }
            receiveSummaryLabel.setText(text + get.failedSuffix());
            // Shows the file currently arriving; full once everything that started has finished.
            receiveSummaryBar.setVisible(true);
            receiveSummaryBar.setProgress(get.active ? currentFileProgress(fileObservableComeList) : 1.0);
        }

        // One extra refresh after activity stops, so the last row shows its final state.
        if (send.active || sendWasActive) {
            listViewSending.refresh();
        }
        if (get.active || receiveWasActive) {
            listViewComing.refresh();
        }
        sendWasActive = send.active;
        receiveWasActive = get.active;
    }

    private static double currentFileProgress(List<FileItemModel> items) {
        for (FileItemModel item : items) {
            if (item.getStatus() == FileItemModel.Status.ACTIVE) {
                return item.getPercentageOfLoadedFile();
            }
        }
        return 0;
    }

    @FXML
    private void handleButtonHoverEnter(MouseEvent event) {

        if (event.getSource() == btn_user) {
            btn_user.setOpacity(0.7);
            tip.setText("About");
            Tooltip.install(btn_user, tip);

        } else if (event.getSource() == btn_min) {

            btn_min.setOpacity(0.7);
            tip.setText("Minimanize");
            Tooltip.install(btn_min, tip);

        } else if (event.getSource() == btn_upload) {

            btn_upload.setOpacity(0.7);
            tip.setText("Send Files");
            Tooltip.install(btn_upload, tip);

        } else if (event.getSource() == btn_download) {

            btn_download.setOpacity(0.7);
            tip.setText("Get Files");
            Tooltip.install(btn_download, tip);



        } else if (event.getSource() == btn_phone) {

            btn_phone.setOpacity(0.7);
            tip.setText("Send from phone");
            Tooltip.install(btn_phone, tip);

        } else if (event.getSource() == btn_exit) {

            btn_exit.setOpacity(0.7);
            tip.setText("Exit");
            Tooltip.install(btn_exit, tip);
        } else if (event.getSource() == btn_app) {
            btn_app.setImage(new Image(getClass().getResource("/images/app.png").toString(), true));
            btn_app.setOpacity(0.7);

        } else if (event.getSource() == btn_app_s) {
            btn_app_s.setImage(new Image(getClass().getResource("/images/app.png").toString(), true));
            btn_app_s.setOpacity(0.7);
        }

    }

    @FXML
    private void handleButtonHoverExit(MouseEvent event) {

        if (event.getSource() == btn_user && btn_selected != btn_user) {
            btn_user.setOpacity(0.5);
            Tooltip.uninstall(btn_user, tip);

        } else if (event.getSource() == btn_min && btn_selected != btn_min) {

            btn_min.setOpacity(0.5);
            Tooltip.uninstall(btn_min, tip);

        } else if (event.getSource() == btn_upload && btn_selected != btn_upload) {

            btn_upload.setOpacity(0.5);
            Tooltip.uninstall(btn_upload, tip);

        } else if (event.getSource() == btn_download && btn_selected != btn_download) {

            btn_download.setOpacity(0.5);
            Tooltip.uninstall(btn_download, tip);



        } else if (event.getSource() == btn_phone && btn_selected != btn_phone) {

            btn_phone.setOpacity(0.5);
            Tooltip.uninstall(btn_phone, tip);

        } else if (event.getSource() == btn_exit && btn_selected != btn_exit) {

            btn_exit.setOpacity(0.5);
            Tooltip.uninstall(btn_exit, tip);

        } else if (event.getSource() == btn_app) {

            btn_app.setOpacity(0.5);
            btn_app.setImage(new Image(getClass().getResource("/images/app-t.png").toString(), true));

        } else if (event.getSource() == btn_app_s) {
            btn_app_s.setOpacity(0.5);
            btn_app_s.setImage(new Image(getClass().getResource("/images/app-t.png").toString(), true));
        }

    }

    public void clientConnected() {

        h_connectwait.setVisible(false);
        btn_download.setDisable(false);
        btn_upload.setDisable(false);
        btn_user.setDisable(false);
    }

    public void showNotifications(String message) {
        Platform.runLater(
                () -> {
                    if (appSettings.getShowTrayNotification() == true) {
                        try {

                            Image programIcon = new Image(getClass().getResource("/images/app.png").toString(), true);

                            TrayNotification tray = new TrayNotification();
                            tray.setTitle("Jet FileTransfer");
                            tray.setMessage(message);
                            tray.setRectangleFill(Paint.valueOf("#e67e22"));
                            tray.setAnimation(Animations.SLIDE);
                            tray.setImage(programIcon);
                            tray.showAndDismiss(Duration.seconds(5));
                        } catch (Exception ex) {
                            System.out.println("hata");
                        }
                    }

                });
    }

    public void runAnimation() {
        Platform.runLater(
                () -> {
                    if (isReadyForAnimation == true) {
                        isReadyForAnimation = false;
                        RotateTransition rt = new RotateTransition(Duration.millis(1000), btn_app_s);
                        rt.setByAngle(360);
                        rt.setAutoReverse(true);
                        rt.playFromStart();
                        btn_app_s.setImage(new Image(getClass().getResource("/images/app.png").toString(), true));
                        btn_app_s.setOpacity(0.7);
                        rt.onFinishedProperty().set(new EventHandler<ActionEvent>() {
                            @Override
                            public void handle(ActionEvent event) {
                                btn_app_s.setOpacity(0.5);
                                btn_app_s.setImage(new Image(getClass().getResource("/images/app-t.png").toString(), true));
                                isReadyForAnimation = true;
                            }

                        });
                    }
                }
        );
    }

    public void notifyUserForProgressedFiles(int count) {
        notificationController.setWaitedFileText(count);
    }

    private void readForShowIpAndPassword() {
        connectionSnackbar = new JFXSnackbar(h_connectwait);
        try {
            connectionSnackbar.enqueue(new JFXSnackbar.SnackbarEvent(
                    new JFXSnackbarLayout("Server " + InetAddress.getLocalHost().getHostAddress() + ":" + appSettings.getPortNumber()),
                    Duration.millis(6000)));
        } catch (UnknownHostException ex) {
            Logger.getLogger(MainFXMLController.class.getName()).log(Level.SEVERE, null, ex);
        }
    }

    public void showThreadStatus(int count) {

        notificationController.setStatusText(count);
    }

    public void setStatusText(boolean isReady) {

        notificationController.setStatusText(isReady);
    }
}

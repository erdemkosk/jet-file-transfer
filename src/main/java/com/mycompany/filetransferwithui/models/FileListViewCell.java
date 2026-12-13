/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package com.mycompany.filetransferwithui.models;

import com.mycompany.filetransferwithui.helpers.Helpers;
import java.io.IOException;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;

/**
 *
 * @author mek
 */
public class FileListViewCell extends ListCell<FileItemModel> {

	private static final Color COLOR_WAITING = Color.web("#95a5a6");
	private static final Color COLOR_ACTIVE = Color.web("#e67e22");
	private static final Color COLOR_DONE = Color.web("#27ae60");
	private static final Color COLOR_FAILED = Color.web("#e74c3c");

	@FXML
	private VBox root;
	@FXML
	private Circle statusDot;
	@FXML
	private Label labelName;
	@FXML
	private Label lblPercent;
	@FXML
	private ProgressBar progressBar;
	@FXML
	private Label lblSize;
	@FXML
	private Label lblSpeed;

	private FXMLLoader mLLoader;

	@Override
	protected void updateItem(FileItemModel file, boolean empty) {
		super.updateItem(file, empty);

		if (empty || file == null) {
			setText(null);
			setGraphic(null);
			return;
		}

		if (mLLoader == null) {
			mLLoader = new FXMLLoader(getClass().getResource("/fxml/ListCell.fxml"));
			mLLoader.setController(this);
			try {
				mLLoader.load();
			} catch (IOException e) {
				e.printStackTrace();
			}
			// Fill the row; leave room for the cell padding and the scroll bar.
			root.prefWidthProperty().bind(widthProperty().subtract(24));
			root.maxWidthProperty().bind(widthProperty().subtract(24));
		}

		FileItemModel.Status status = file.getStatus();
		long total = file.getTotalBytes();
		long done = status == FileItemModel.Status.DONE ? total : file.getTransferredBytes();
		double fraction = status == FileItemModel.Status.DONE ? 1.0 : file.getPercentageOfLoadedFile();

		labelName.setText(String.valueOf(file.getFileName()));
		progressBar.setProgress(fraction);
		progressBar.getStyleClass().removeAll("done", "failed");

		switch (status) {
			case WAITING:
				statusDot.setFill(COLOR_WAITING);
				lblPercent.setText("");
				lblSize.setText(Helpers.NumericHelper.formatBytes(total));
				lblSpeed.setText("Waiting");
				break;
			case ACTIVE:
				statusDot.setFill(COLOR_ACTIVE);
				lblPercent.setText(percentText(fraction));
				lblSize.setText(Helpers.NumericHelper.formatBytes(done) + " / " + Helpers.NumericHelper.formatBytes(total));
				lblSpeed.setText(speedText(file.getSpeedBytesPerSecond(), total - done));
				break;
			case DONE:
				statusDot.setFill(COLOR_DONE);
				progressBar.getStyleClass().add("done");
				lblPercent.setText("100%");
				lblSize.setText(Helpers.NumericHelper.formatBytes(total));
				lblSpeed.setText("Done in " + file.getTime());
				break;
			case FAILED:
			default:
				statusDot.setFill(COLOR_FAILED);
				progressBar.getStyleClass().add("failed");
				lblPercent.setText(percentText(fraction));
				lblSize.setText(Helpers.NumericHelper.formatBytes(done) + " / " + Helpers.NumericHelper.formatBytes(total));
				lblSpeed.setText("Failed");
				break;
		}

		setText(null);
		setGraphic(root);
	}

	private static String percentText(double fraction) {
		return (int) Math.floor(fraction * 100) + "%";
	}

	/** "85.2 MB/s, 0:12 left", or a placeholder until the first speed sample arrives. */
	public static String speedText(long bytesPerSecond, long remainingBytes) {
		if (bytesPerSecond <= 0) {
			return "Starting...";
		}
		long secondsLeft = (remainingBytes + bytesPerSecond - 1) / bytesPerSecond;
		return Helpers.NumericHelper.formatBytes(bytesPerSecond) + "/s \u00b7 "
				+ Helpers.NumericHelper.formatDuration(secondsLeft) + " left";
	}
}

package org.uygar.postit.post;

import javafx.beans.property.*;
import org.jetbrains.annotations.NotNull;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import org.uygar.postit.post.attachments.WebLink;
import org.uygar.postit.post.properties.Colore;
import org.uygar.postit.post.properties.Reminder;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Vector;

public class PostIt {

    // DB Order: id, priority, colore, postid, creationdate, text

    private IntegerProperty id, postFatherId, priority;
    private SimpleObjectProperty<LocalDateTime> dataCreazione, dataScadenza;
    private SimpleStringProperty titolo;
    private SimpleObjectProperty<Colore> colore;
    private SimpleStringProperty testo;
    private SimpleBooleanProperty fatto;
    private final BooleanProperty hasDocument = new SimpleBooleanProperty(false);
    private final IntegerProperty markupCount = new SimpleIntegerProperty(0);
    private final ObservableList<WebLink> links = FXCollections.observableArrayList();
    private final IntegerProperty attachmentCount = new SimpleIntegerProperty(0);
    private final IntegerProperty reminder = new SimpleIntegerProperty(Reminder.AT_DEADLINE.minutesBefore);

    public PostIt(int id, int fatherId, boolean fatto, String titolo, String testo, LocalDateTime dataCreazione, LocalDateTime dataFine, Colore colore, int priority) {
        this.id = new SimpleIntegerProperty(id);
        this.postFatherId = new SimpleIntegerProperty(fatherId);
        this.priority = new SimpleIntegerProperty(priority);
        this.fatto = new SimpleBooleanProperty(fatto);
        this.titolo = new SimpleStringProperty(titolo);
        this.testo = new SimpleStringProperty(testo);
        this.dataCreazione = new SimpleObjectProperty<>(dataCreazione);
        this.dataScadenza = new SimpleObjectProperty<>(dataFine);
        this.colore = new SimpleObjectProperty<>(colore);
    }

    public PostIt(int id, boolean fatto, String titolo, String testo, LocalDateTime dataCreazione, LocalDateTime dataFine, Colore colore, int priority) {
        this(id, -1, fatto, titolo, testo, dataCreazione, dataFine, colore, priority);
    }

    public int getId() {
        return id.get();
    }
    public IntegerProperty idProperty() {
        return id;
    }
    public void setId(int id) {
        this.id.set(id);
    }

    public int getPostFatherId() {
        return postFatherId.get();
    }
    public IntegerProperty postFatherIdProperty() {
        return postFatherId;
    }
    public void setPostFatherId(int postFatherId) {
        this.postFatherId.set(postFatherId);
    }

    public int getPriority() {
        return priority.get();
    }
    public IntegerProperty priorityProperty() {
        return priority;
    }
    public void setPriority(int priority) {
        this.priority.set(priority);
    }

    public boolean isFatto() {
        return fatto.get();
    }
    public SimpleBooleanProperty fattoProperty() {
        return fatto;
    }
    public void setFatto(boolean fatto) {
        this.fatto.set(fatto);
    }

    public String getTitolo() {
        return titolo.get();
    }
    public SimpleStringProperty titoloProperty() {
        return titolo;
    }
    public void setTitolo(String titolo) {
        this.titolo.set(titolo);
    }

    public String getTesto() {
        return testo.get();
    }
    public SimpleStringProperty testoProperty() {
        return testo;
    }
    public void setTesto(String testo) {
        this.testo.set(testo);
    }

    public LocalDateTime getDataCreazione() {
        return dataCreazione.get();
    }
    public SimpleObjectProperty<LocalDateTime> dataCreazioneProperty() {
        return dataCreazione;
    }
    public void setDataCreazione(LocalDateTime dataCreazione) {
        this.dataCreazione.set(dataCreazione);
    }

    public LocalDateTime getDataScadenza() {
        return dataScadenza.get();
    }
    public SimpleObjectProperty<LocalDateTime> dataScadenzaProperty() {
        return dataScadenza;
    }
    public void setDataScadenza(LocalDateTime dataScadenza) {
        this.dataScadenza.set(dataScadenza);
    }

    public Colore getColore() {
        return colore.get();
    }
    public SimpleObjectProperty<Colore> coloreProperty() {
        return colore;
    }
    public void setColore(Colore colore) {
        this.colore.set(colore);
    }

    /**
     * Minutes before the deadline at which the reminder fires, or
     * {@link Reminder#NONE} when no reminder is wanted.
     */
    public int getReminder() {
        return reminder.get();
    }
    public IntegerProperty reminderProperty() {
        return reminder;
    }
    public void setReminder(int reminder) {
        this.reminder.set(reminder);
    }

    /** Whether the post-it has been written as a rich document. */
    /** Highlights, notes and drawings in the PDFs attached to the post-it. */
    public int getMarkupCount() {
        return markupCount.get();
    }

    public IntegerProperty markupCountProperty() {
        return markupCount;
    }

    public void setMarkupCount(int count) {
        markupCount.set(count);
    }

    public boolean hasDocument() {
        return hasDocument.get();
    }
    public BooleanProperty hasDocumentProperty() {
        return hasDocument;
    }
    public void setHasDocument(boolean hasDocument) {
        this.hasDocument.set(hasDocument);
    }

    /** The web links saved in the post-it. */
    public ObservableList<WebLink> getLinks() {
        return links;
    }

    public int getAttachmentCount() {
        return attachmentCount.get();
    }
    public IntegerProperty attachmentCountProperty() {
        return attachmentCount;
    }
    public void setAttachmentCount(int count) {
        this.attachmentCount.set(count);
    }

    public boolean hasReminder() {
        return getReminder() >= 0;
    }

    public LocalDateTime getReminderTime() {
        return hasReminder() ? getDataScadenza().minusMinutes(getReminder()) : null;
    }

    public boolean isExpiredAndTodo() {
        return isExpired() && isUndone();
    }
    public boolean isExpired() {
       return LocalDateTime.now().isAfter(dataScadenza.get());
    }
    public boolean isUndone() {
        return !isFatto();
    }

    @Override
    public boolean equals(Object obj) {
        if (obj instanceof PostIt)
            return this.getDataCreazione().isEqual(((PostIt) obj).getDataCreazione());
        return false;
    }

    public static PostIt empty() {
        return new PostIt(-1, false, "", "",
                LocalDateTime.now(), LocalDateTime.now(), Colore.GIALLO, -1);
    }

}
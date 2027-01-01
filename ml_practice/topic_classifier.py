from sklearn.model_selection import train_test_split
from sklearn.feature_extraction.text import CountVectorizer
from sklearn.naive_bayes import MultinomialNB
from sklearn.pipeline import make_pipeline
from sklearn.metrics import accuracy_score, confusion_matrix

articles = [
    "The cricket team won the match",
    "The football player scored two goals",
    "The tennis tournament starts tomorrow",
    "The captain selected the cricket squad",
    "The basketball team won the final",
    "The athlete broke a running record",
    "The company launched a new smartphone",
    "Artificial intelligence is changing software",
    "The laptop has a powerful processor",
    "Developers created a new mobile application",
    "The computer uses a faster chip",
    "The software company released an update"
]

labels = ["sports"] * 6 + ["technology"] * 6

X_train, X_test, y_train, y_test = train_test_split(
    articles, labels,
    test_size=0.25,
    random_state=42,
    stratify=labels
)

model = make_pipeline(CountVectorizer(), MultinomialNB())
model.fit(X_train, y_train)

predictions = model.predict(X_test)

print("Training articles:", len(X_train))
print("Testing articles:", len(X_test))
print(f"Accuracy: {accuracy_score(y_test, predictions):.2%}")
print("Confusion matrix:")
print(confusion_matrix(y_test, predictions))

while True:
    text = input("\nEnter an article or 'exit': ")
    if text.strip().lower() == "exit":
        break
    print("Predicted topic:", model.predict([text])[0])
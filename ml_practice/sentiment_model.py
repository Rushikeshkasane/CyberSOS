from sklearn.feature_extraction.text import CountVectorizer
from sklearn.naive_bayes import MultinomialNB
from sklearn.pipeline import make_pipeline

reviews = [
    "The movie was excellent",
    "The acting was great",
    "I loved the story",
    "The film was boring",
    "The acting was terrible",
    "I hated the story"
]

# 1 = Positive, 0 = Negative
labels = [1, 1, 1, 0, 0, 0]

model = make_pipeline(
    CountVectorizer(),
    MultinomialNB()
)

model.fit(reviews, labels)

while True:
    review = input("\nEnter a movie review (or 'exit'): ")

    if review.lower() == "exit":
        break

    prediction = model.predict([review])[0]

    if prediction == 1:
        print("Predicted sentiment: Positive")
    else:
        print("Predicted sentiment: Negative")
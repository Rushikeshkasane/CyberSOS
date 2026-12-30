import joblib
from sklearn.pipeline import make_pipeline
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.svm import LinearSVC

texts = [
    "The service was excellent",
    "I enjoyed the delivery",
    "The product works well",
    "The experience was pleasant",
    "The service was terrible",
    "The delivery was disappointing",
    "The product broke immediately",
    "The experience was frustrating",
]

labels = [
    "positive", "positive", "positive", "positive",
    "negative", "negative", "negative", "negative",
]

model = make_pipeline(
    TfidfVectorizer(ngram_range=(1, 2)),
    LinearSVC()
)

model.fit(texts, labels)
joblib.dump(model, "sentiment_model.joblib")
print("Model saved.")
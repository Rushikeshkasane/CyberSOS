
from pathlib import Path
import pandas as pd
import joblib
from sklearn.feature_extraction.text import TfidfVectorizer

# Backend folder
backend = Path(__file__).resolve().parent.parent

# File paths
input_file = backend / "datasets" / "processed" / "cleaned_messages.csv"
output_file = backend / "datasets" / "processed" / "tfidf_features.csv"
model_file = backend / "ml" / "tfidf_vectorizer.pkl"

# Read cleaned dataset
df = pd.read_csv(input_file)

# Create TF-IDF vectorizer
vectorizer = TfidfVectorizer(
    max_features=3000,
    ngram_range=(1, 2)
)

# Convert text into numerical features
X = vectorizer.fit_transform(df["cleaned_message"])

# Save vectorizer
joblib.dump(vectorizer, model_file)

# Save numerical features for inspection
features = pd.DataFrame(
    X.toarray(),
    columns=vectorizer.get_feature_names_out()
)

features["label"] = df["label"].values
features.to_csv(output_file, index=False)

print("TF-IDF vectorization completed!")
print("Number of messages:", X.shape[0])
print("Number of features:", X.shape[1])
print("Vectorizer saved:", model_file)

from sklearn.feature_extraction.text import CountVectorizer

reviews = [
    "The movie was excellent",
    "The story was boring",
    "Great acting and music"
]

vectorizer = CountVectorizer()
counts = vectorizer.fit_transform(reviews)

print("Columns:", vectorizer.get_feature_names_out())
print("Word counts:")
print(counts.toarray())
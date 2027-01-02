reviews = [
    "The movie was excellent",
    "The story was boring",
    "Great acting and music"
]

for review in reviews:
    words = review.lower().split()
    print("Review:", review)
    print("Words:", words)
    print("Word count:", len(words))
    print()
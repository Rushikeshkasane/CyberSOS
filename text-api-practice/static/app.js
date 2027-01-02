const form = document.querySelector("#review-form");
const reviewInput = document.querySelector("#review-text");
const button = document.querySelector("#predict-button");
const result = document.querySelector("#result");
const resultText = document.querySelector("#result-text");

form.addEventListener("submit", async (event) => {
  event.preventDefault();
  result.hidden = false;
  result.classList.remove("error");
  resultText.textContent = "Predicting...";
  button.disabled = true;

  try {
    const response = await fetch("/predict", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ text: reviewInput.value }),
    });
    const data = await response.json();

    if (!response.ok) {
      throw new Error(data.error || `Request failed (${response.status}).`);
    }

    resultText.textContent = `Sentiment: ${data.sentiment}`;
  } catch (error) {
    result.classList.add("error");
    resultText.textContent = error.message || "Could not reach the prediction service.";
  } finally {
    button.disabled = false;
  }
});

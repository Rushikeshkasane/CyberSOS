"""Build a labeled, synthetic 100-message Marathi SMS practice dataset."""

from __future__ import annotations

import csv
import json
import unicodedata
from collections import Counter
from pathlib import Path
from typing import Any


ROOT = Path(__file__).resolve().parents[1]
SOURCE_PATH = ROOT / "datasets" / "raw" / "marathi_sms_test_small.csv"
OUTPUT_PATH = ROOT / "datasets" / "raw" / "marathi_sms_100.csv"
METADATA_PATH = ROOT / "datasets" / "raw" / "marathi_sms_100_metadata.json"
EXPECTED_COLUMNS = ["text", "label"]

# These are newly authored illustrative examples, not reports of actual fraud.
SYNTHETIC_MESSAGES: list[tuple[str, str, str]] = [
    # Spam: OTP fraud (6)
    ("OTP fraud", "spam", "तुमचा UPI OTP <OTP> थांबवण्यासाठी <URL> वर टाका, नाहीतर खाते लॉक होईल."),
    ("OTP fraud", "spam", "KYC OTP verify करा; आजची मुदत संपते, लगेच <URL> उघडा."),
    ("OTP fraud", "spam", "बँकेचा OTP <OTP> पाठवा आणि pending refund त्वरित मिळवा."),
    ("OTP fraud", "spam", "तुमच्या नंबरवरचा OTP सांगा; SIM बंद होण्यापासून वाचवा. कॉल <PHONE>."),
    ("OTP fraud", "spam", "अनधिकृत व्यवहार cancel करण्यासाठी OTP <OTP> या लिंकवर भरा <URL>."),
    ("OTP fraud", "spam", "Prize claim साठी verification code <OTP> reply करा; वेळ फक्त ५ मिनिटे."),
    # Spam: bank-account fraud (6)
    ("Bank account fraud", "spam", "तुमचं अकाउंट verify नाही; कार्ड details अपडेट करायला <URL> उघडा."),
    ("Bank account fraud", "spam", "बँक खाते आज बंद होईल; कार्डचा PIN verify करण्यासाठी <URL> उघडा."),
    ("Bank account fraud", "spam", "तुमचा refund अडकला आहे, खाते क्रमांक व कार्ड माहिती <URL> वर भरा."),
    ("Bank account fraud", "spam", "Account freeze टाळण्यासाठी net banking password लगेच update करा <URL>."),
    ("Bank account fraud", "spam", "तुमचे debit card block झाले आहे. पुन्हा सुरू करण्यासाठी <PHONE> वर संपर्क करा."),
    ("Bank account fraud", "spam", "बँकेकडून बोलतोय, खात्यातील रक्कम सुरक्षित करण्यासाठी तपशील सांगा."),
    # Spam: KYC fraud (5)
    ("KYC fraud", "spam", "PAN KYC pending आहे; सेवा बंद होण्याआधी कागदपत्रे <URL> वर upload करा."),
    ("KYC fraud", "spam", "आजच Aadhaar verification करा, नाहीतर mobile banking थांबेल <URL>."),
    ("KYC fraud", "spam", "KYC update साठी छोटा form भरा आणि OTP <OTP> आमच्या agent ला सांगा."),
    ("KYC fraud", "spam", "तुमचे खाते verify नाही. खाते चालू ठेवण्यासाठी लगेच <URL> वर माहिती द्या."),
    ("KYC fraud", "spam", "सरकारी नियमांनुसार KYC बाकी; विलंब शुल्क टाळण्यासाठी <PHONE> वर बोला."),
    # Spam: lottery and prize scams (6)
    ("Lottery and prize scams", "spam", "अभिनंदन! तुमचा नंबर lucky draw मध्ये निवडला. बक्षीस मिळवण्यासाठी <URL> भरा."),
    ("Lottery and prize scams", "spam", "मोठी लॉटरी लागली आहे; रक्कम release करण्यासाठी processing fee पाठवा."),
    ("Lottery and prize scams", "spam", "तुम्ही नवीन फोन जिंकला! courier charge आधी भरा <URL>."),
    ("Lottery and prize scams", "spam", "आजची खास भेट तुमच्यासाठी, claim code <OTP> घेऊन लगेच <PHONE> ला call करा."),
    ("Lottery and prize scams", "spam", "मोफत shopping voucher मिळवा; bank details देण्यासाठी ही link उघडा <URL>."),
    ("Lottery and prize scams", "spam", "Lucky customer म्हणून निवड झाली, prize tax आधी भरा मग बक्षीस मिळेल."),
    # Spam: job and loan scams (7)
    ("Job and loan scams", "spam", "घरून काम करून रोज मोठी कमाई करा; interview आधी registration fee भरा."),
    ("Job and loan scams", "spam", "तुमचा resume निवडला! नोकरी confirm करण्यासाठी training charge <URL> वर भरा."),
    ("Job and loan scams", "spam", "No documents loan मंजूर. खाते activate करण्यासाठी advance amount पाठवा."),
    ("Job and loan scams", "spam", "तत्काळ सरकारी नोकरीची जागा; form fee जमा करा <URL>."),
    ("Job and loan scams", "spam", "Loan limit वाढवून देतो, processing साठी आधी OTP <OTP> सांगा."),
    ("Job and loan scams", "spam", "Part time data entry job, guaranteed income; security deposit आजच भरा."),
    ("Job and loan scams", "spam", "तुमच्या नावावर pre-approved loan आहे. मंजुरीसाठी <PHONE> वर कागदपत्रे पाठवा."),
    # Spam: electricity and delivery scams (8)
    ("Electricity and delivery scams", "spam", "वीज जोडणी आज रात्री कट होईल; बिल भरण्यासाठी हा payment link वापरा <URL>."),
    ("Electricity and delivery scams", "spam", "मीटरमध्ये समस्या आहे, दंड टाळण्यासाठी त्वरित <PHONE> वर पैसे भरा."),
    ("Electricity and delivery scams", "spam", "Parcel address incomplete; पुन्हा delivery साठी ₹18 भरा <URL>."),
    ("Electricity and delivery scams", "spam", "कुरिअरचा address नीट नाही; delivery परत हवी असेल तर <URL> वर confirm करा."),
    ("Electricity and delivery scams", "spam", "बिल थकले म्हणून वीज बंद होणार; officer शी बोलण्यासाठी <PHONE> दाबा."),
    ("Electricity and delivery scams", "spam", "Delivery hold वर आहे. छोटा शुल्क भरून parcel सोडवा <URL>."),
    ("Electricity and delivery scams", "spam", "वीज बिलात subsidy मिळाली आहे; claim करण्यासाठी bank माहिती <URL> वर द्या."),
    ("Electricity and delivery scams", "spam", "तुमच्या नावाचे parcel customs मध्ये अडकले, release fee आजच पाठवा."),
    # Ham: genuine personal messages (10)
    ("Genuine personal messages", "ham", "मी स्टेशनवर पोहोचलो आहे, तू निघालास की कळव."),
    ("Genuine personal messages", "ham", "आज आजींकडे जेवायला जाऊया का? सगळे सहाला जमणार आहेत."),
    ("Genuine personal messages", "ham", "कालची वही माझ्याकडे राहिली, उद्या वर्गात आणतो."),
    ("Genuine personal messages", "ham", "घरी येताना दूध आणि पोहे घेऊन येशील का?"),
    ("Genuine personal messages", "ham", "मी थोडा उशिरा येईन; डॉक्टरांकडे गर्दी आहे."),
    ("Genuine personal messages", "ham", "नवीन घराचा पत्ता group मध्ये पाठवला आहे, पाहून घे."),
    ("Genuine personal messages", "ham", "आजचा सामना मस्त होता, उद्या चहाला भेटू."),
    ("Genuine personal messages", "ham", "तुझी पुस्तकं कपाटाच्या वरच्या कप्प्यात ठेवली आहेत."),
    ("Genuine personal messages", "ham", "Mala office la late hoil, dabba fridge madhe thev."),
    ("Genuine personal messages", "ham", "पिकनिकसाठी टोपी आणि पाण्याची बाटली सोबत ठेव."),
    # Ham: genuine bank notifications (8)
    ("Genuine bank notifications", "ham", "तुमच्या खात्यात जमा झालेल्या व्याजाची नोंद passbook मध्ये दिसेल."),
    ("Genuine bank notifications", "ham", "ATM मधून केलेला व्यवहार पूर्ण झाला; पावती सुरक्षित ठेवा."),
    ("Genuine bank notifications", "ham", "तुमचे मासिक खाते विवरण app मध्ये उपलब्ध आहे."),
    ("Genuine bank notifications", "ham", "आजच्या UPI व्यवहाराची पावती तुमच्या banking app मध्ये जतन झाली."),
    ("Genuine bank notifications", "ham", "Recurring deposit चा हप्ता नियोजित तारखेला जमा झाला."),
    ("Genuine bank notifications", "ham", "डेबिट कार्डची विनंती नोंदली आहे; स्थिती अधिकृत app मध्ये तपासा."),
    ("Genuine bank notifications", "ham", "तुमच्या खात्यातून वीज बिलाची रक्कम भरली गेली आहे."),
    ("Genuine bank notifications", "ham", "बँकेचे शाखा वेळापत्रक बदलले आहे; अधिकृत सूचनेत तपशील पहा."),
    # Ham: genuine OTP messages (5)
    ("Genuine OTP messages", "ham", "तुमचा login OTP <OTP> आहे. तुम्ही विनंती केली नसेल तर दुर्लक्ष करा."),
    ("Genuine OTP messages", "ham", "पासवर्ड बदलण्यासाठीचा code <OTP> काही मिनिटांत expire होईल."),
    ("Genuine OTP messages", "ham", "तुमच्या app sign-in साठी OTP <OTP> वापरा; support कधीही तो विचारणार नाही."),
    ("Genuine OTP messages", "ham", "खरेदीची पुष्टी करण्यासाठी तुमचा OTP <OTP> दाखवा."),
    ("Genuine OTP messages", "ham", "तुमची सुरक्षित login विनंती आली आहे. code <OTP> कोणाशीही share करू नका."),
    # Ham: genuine service notifications (15)
    ("Genuine service notifications", "ham", "पाणीपुरवठा उद्या सकाळी देखभालीमुळे दोन तास बंद राहील."),
    ("Genuine service notifications", "ham", "तुमची बस नेहमीच्या थांब्यावरून पाच मिनिटांनी सुटेल."),
    ("Genuine service notifications", "ham", "लायब्ररीतील पुस्तकाची परत करण्याची तारीख सोमवारपर्यंत वाढवली आहे."),
    ("Genuine service notifications", "ham", "तुमची डॉक्टरांची भेट उद्या दुपारी तीन वाजता निश्चित आहे."),
    ("Genuine service notifications", "ham", "इंटरनेट सेवा परिसरातील दुरुस्तीमुळे काही वेळ मंद असू शकते."),
    ("Genuine service notifications", "ham", "तुमचा mobile recharge यशस्वी झाला; validity app मध्ये पाहा."),
    ("Genuine service notifications", "ham", "कचरा संकलनाची गाडी आज नेहमीपेक्षा लवकर येणार आहे."),
    ("Genuine service notifications", "ham", "रेल्वेचे वेळापत्रक बदलले आहे, प्रवासापूर्वी अधिकृत board तपासा."),
    ("Genuine service notifications", "ham", "तक्रार क्रमांक नोंदला आहे; उत्तर मिळाल्यावर कळवले जाईल."),
    ("Genuine service notifications", "ham", "शाळेची पालकसभा शुक्रवारी संध्याकाळी आयोजित केली आहे."),
    ("Genuine service notifications", "ham", "तुमची online appointment यशस्वीपणे रद्द झाली आहे."),
    ("Genuine service notifications", "ham", "घरपोच पुस्तकाची मागणी स्वीकारली; delivery वेळ app मध्ये दिसेल."),
    ("Genuine service notifications", "ham", "मोबाईल नेटवर्कचे नियोजित काम रात्री पूर्ण होईल."),
    ("Genuine service notifications", "ham", "बस पास नूतनीकरणाची पावती तुमच्या खात्यात उपलब्ध आहे."),
    ("Genuine service notifications", "ham", "आज उद्यान दुरुस्तीमुळे बंद आहे; उद्यापासून पुन्हा खुले राहील."),
]


def _normalized_text(text: str) -> str:
    return " ".join(unicodedata.normalize("NFC", text).casefold().split())


def _read_original() -> list[dict[str, str]]:
    with SOURCE_PATH.open(encoding="utf-8-sig", newline="") as stream:
        reader = csv.DictReader(stream)
        if reader.fieldnames != EXPECTED_COLUMNS:
            raise ValueError(
                f"Expected original columns {EXPECTED_COLUMNS}, got {reader.fieldnames}"
            )
        rows = list(reader)
    if len(rows) != 24:
        raise ValueError(f"Expected 24 original messages, found {len(rows)}.")
    if Counter(row["label"] for row in rows) != Counter({"spam": 12, "ham": 12}):
        raise ValueError("Expected 12 existing spam and 12 existing ham messages.")
    return rows


def _validate_rows(rows: list[dict[str, str]]) -> None:
    if len(SYNTHETIC_MESSAGES) != 76:
        raise ValueError(f"Expected 76 additions, got {len(SYNTHETIC_MESSAGES)}.")
    if Counter(label for _, label, _ in SYNTHETIC_MESSAGES) != Counter(
        {"spam": 38, "ham": 38}
    ):
        raise ValueError("Synthetic additions must contain 38 spam and 38 ham.")
    normalized = [_normalized_text(row["text"]) for row in rows]
    if any(not text for text in normalized):
        raise ValueError("Dataset contains an empty message.")
    if len(set(normalized)) != 100:
        raise ValueError("Dataset contains duplicate or normalization-equivalent text.")
    if Counter(row["label"] for row in rows) != Counter({"spam": 50, "ham": 50}):
        raise ValueError("Final dataset must contain exactly 50 spam and 50 ham.")


def main() -> None:
    original_rows = _read_original()
    generated_rows = [
        {"text": text, "label": label}
        for _, label, text in SYNTHETIC_MESSAGES
    ]
    rows = original_rows + generated_rows
    _validate_rows(rows)

    OUTPUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    with OUTPUT_PATH.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=EXPECTED_COLUMNS)
        writer.writeheader()
        writer.writerows(rows)

    category_counts = Counter(category for category, _, _ in SYNTHETIC_MESSAGES)
    metadata: dict[str, Any] = {
        "dataset_name": OUTPUT_PATH.name,
        "dataset_type": "augmented synthetic Marathi SMS spam/ham practice dataset",
        "synthetic_notice": (
            "The 76 added messages were synthetically authored for practice. "
            "They are not verified real incidents, and the spam label is not "
            "proof of fraud."
        ),
        "source_dataset": SOURCE_PATH.name,
        "original_rows_retained": len(original_rows),
        "new_synthetic_rows": len(generated_rows),
        "row_count": len(rows),
        "columns": EXPECTED_COLUMNS,
        "label_counts": dict(Counter(row["label"] for row in rows)),
        "new_synthetic_label_counts": dict(
            Counter(label for _, label, _ in SYNTHETIC_MESSAGES)
        ),
        "new_synthetic_category_counts": dict(sorted(category_counts.items())),
        "synthetic_examples": [
            {"category": category, "label": label, "text": text}
            for category, label, text in SYNTHETIC_MESSAGES
        ],
        "privacy_note": (
            "No real personal identifiers or phone numbers were added. "
            "Visible URL, phone, and OTP tokens are placeholders."
        ),
    }
    METADATA_PATH.write_text(
        json.dumps(metadata, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print(f"Created: {OUTPUT_PATH}")
    print(f"Metadata: {METADATA_PATH}")
    print(f"Rows: {len(rows)} (24 original + {len(generated_rows)} synthetic)")
    print(f"Labels: {metadata['label_counts']}")
    print(f"Synthetic categories: {metadata['new_synthetic_category_counts']}")


if __name__ == "__main__":
    main()

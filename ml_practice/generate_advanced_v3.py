"""Generate a separate, explicitly synthetic Marathi SMS v3 dataset."""

from __future__ import annotations

import argparse
import csv
import json
import random
import re
import unicodedata
from collections import Counter, defaultdict
from datetime import date
from pathlib import Path
from typing import Any

from ml_practice.generate_advanced_datasets import NearDuplicateIndex, _norm


ROOT = Path(__file__).resolve().parents[1]
DATA_DIR = Path(__file__).resolve().parent / "data"
DATASET_PATH = DATA_DIR / "marathi_sms_advanced_v3.csv"
METADATA_PATH = DATA_DIR / "marathi_sms_advanced_v3_metadata.json"
REGRESSION_PATH = DATA_DIR / "marathi_sms_advanced_v3_regression.csv"
RANDOM_STATE = 20261230
MESSAGES_PER_SCRIPT_FAMILY = 27
SPLIT_CATEGORY_COUNTS = {"train": 8, "validation": 2, "test": 2}
CSV_COLUMNS = [
    "text",
    "label",
    "category",
    "script",
    "group_id",
    "template_id",
    "split",
    "source",
]
REGRESSION_COLUMNS = ["case_id", "text", "label", "script", "category", "source"]
DEVANAGARI_TRANSLATIONS = {
    'access': 'अॅक्सेस',
    'account': 'अकाउंट',
    'account history': 'खाते नोंद',
    'account security': 'खाते सुरक्षा',
    'address': 'पत्ता',
    'address mismatch': 'पत्त्यात तफावत',
    'agent': 'एजंट',
    'alert': 'सूचना',
    'amount': 'रक्कम',
    'app': 'अॅप',
    'applicant': 'अर्जदार',
    'application': 'अर्ज',
    'approve': 'मंजूर',
    'approved': 'मंजूर',
    'assignment': 'काम',
    'assistance': 'मदत',
    'bag': 'पिशवी',
    'bank': 'बँक',
    'bank account': 'बँक खाते',
    'bank details': 'बँक तपशील',
    'bank statement': 'बँक विवरण',
    'banking': 'बँकिंग',
    'bill': 'बिल',
    'board': 'फलक',
    'bonus': 'बोनस',
    'booking': 'आरक्षण',
    'calendar': 'दिनदर्शिका',
    'call': 'फोन',
    'caller': 'फोन करणारी व्यक्ती',
    'cancel': 'रद्द',
    'candidate': 'उमेदवार',
    'card': 'कार्ड',
    'card details': 'कार्ड तपशील',
    'card payment': 'कार्ड व्यवहार',
    'care': 'सेवा',
    'cash': 'रोख',
    'cashback': 'परतावा',
    'charge': 'चार्ज',
    'chargeback': 'परतावा',
    'check': 'तपासा',
    'cheque': 'धनादेश',
    'citizen': 'नागरिक',
    'claim': 'क्लेम',
    'class': 'वर्ग',
    'code': 'कोड',
    'collect': 'कलेक्ट',
    'college': 'महाविद्यालय',
    'complaint': 'तक्रार',
    'confirm': 'पुष्टी',
    'confirmation': 'पुष्टी',
    'connection': 'जोडणी',
    'contest': 'स्पर्धा',
    'contestant': 'स्पर्धक',
    'coupon': 'कूपन',
    'courier': 'कुरिअर',
    'credit': 'जमा',
    'credit history': 'पतइतिहास',
    'customer': 'कस्टमर',
    'customer care': 'कस्टमर केअर',
    'customer care मधून': 'कस्टमर केअरमधून',
    'customer id': 'ग्राहक क्रमांक',
    'customer record': 'ग्राहक नोंद',
    'customs': 'सीमाशुल्क',
    'data': 'माहिती',
    'data entry': 'माहिती नोंद',
    'date': 'तारीख',
    'debit': 'वजा',
    'debit card': 'डेबिट कार्ड',
    'delivery': 'डिलिव्हरी',
    'department': 'विभाग',
    'deposit': 'डिपॉझिट',
    'depot': 'गोदाम',
    'details': 'तपशील',
    'device': 'उपकरण',
    'digital': 'डिजिटल',
    'disconnect': 'डिस्कनेक्ट',
    'discount': 'सवलत',
    'dispute': 'वाद',
    'draw': 'सोडत',
    'driver': 'चालक',
    'electricity': 'वीज',
    'electricity connection': 'वीज जोडणी',
    'electricity department': 'वीज विभाग',
    'electricity subsidy': 'वीज अनुदान',
    'email': 'ईमेल',
    'employee': 'कर्मचारी',
    'entry': 'नोंद',
    'fee': 'शुल्क',
    'file': 'फाइल',
    'form': 'अर्ज',
    'forward': 'फॉरवर्ड',
    'gift': 'भेटवस्तू',
    'government': 'सरकार',
    'government benefit': 'सरकारी लाभ',
    'government job': 'सरकारी नोकरी',
    'government office': 'सरकारी कार्यालय',
    'government scheme': 'सरकारी योजना',
    'grocery': 'किराणा',
    'group': 'गट',
    'guarantee': 'हमी',
    'guaranteed': 'हमीचे',
    'guaranteed placement': 'निश्चित नोकरी',
    'history': 'इतिहास',
    'hold': 'स्थगित',
    'home': 'घर',
    'hr': 'मानव संसाधन विभाग',
    'id': 'ओळखपत्र',
    'identity': 'आयडेंटिटी',
    'identity check': 'ओळख पडताळणी',
    'identity details': 'ओळख तपशील',
    'in': 'इन',
    'information': 'माहिती',
    'install': 'स्थापित',
    'insurance fee': 'विमा शुल्क',
    'interest': 'व्याज',
    'internet': 'इंटरनेट',
    'internship': 'प्रशिक्षणार्थी पद',
    'interview': 'मुलाखत',
    'job': 'जॉब',
    'joining': 'रुजू होणे',
    'kyc': 'केवायसी',
    'lab': 'प्रयोगशाळा',
    'library': 'वाचनालय',
    'limit': 'मर्यादा',
    'link': 'लिंक',
    'loan': 'कर्ज',
    'loan limit': 'कर्ज मर्यादा',
    'login': 'लॉगिन',
    'lottery': 'लॉटरी',
    'lottery ticket': 'लॉटरी तिकीट',
    'lottery चा': 'लॉटरीचा',
    'lucky': 'भाग्यवान',
    'lucky draw': 'सोडत',
    'mailbox': 'पत्रपेटी',
    'meeting': 'बैठक',
    'message': 'संदेश',
    'meter': 'मीटर',
    'minimum': 'किमान',
    'missing': 'गहाळ',
    'mobile': 'मोबाईल',
    'mobile number': 'मोबाईल क्रमांक',
    'money': 'पैसे',
    'monthly': 'मासिक',
    'net': 'नेट',
    'net banking': 'नेट बँकिंग',
    'notes': 'नोंदी',
    'notice': 'सूचना',
    'number': 'क्रमांक',
    'offer': 'ऑफर',
    'offer letter': 'नियुक्ती पत्र',
    'office': 'कार्यालय',
    'official': 'अधिकृत',
    'official support': 'अधिकृत मदत',
    'one-time': 'एकवेळचा',
    'one-time code': 'एकवेळचा संकेतांक',
    'online': 'ऑनलाइन',
    'online contest': 'ऑनलाइन स्पर्धा',
    'online form': 'ऑनलाइन अर्ज',
    'online transactions': 'ऑनलाइन व्यवहार',
    'order': 'ऑर्डर',
    'otp': 'ओटीपी',
    'package': 'पार्सल',
    'pan': 'पॅन',
    'parcel': 'पार्सल',
    'password': 'गुप्तशब्द',
    'pay': 'पेमेंट',
    'payment': 'पेमेंट',
    'pending': 'प्रलंबित',
    'pension bonus': 'निवृत्तीवेतन बोनस',
    'personal': 'वैयक्तिक',
    'personal loan': 'वैयक्तिक कर्ज',
    'phone': 'फोन',
    'pin': 'पिन',
    'plan': 'नियोजन',
    'planning': 'नियोजन',
    'points': 'गुण',
    'portal': 'पोर्टल',
    'power account': 'वीज खाते',
    'power statement': 'वीज विवरण',
    'practical': 'प्रात्यक्षिक',
    'pre': 'पूर्व',
    'pre-approved': 'आधीच मंजूर',
    'prize': 'बक्षीस',
    'prize money': 'बक्षिसाची रक्कम',
    'problem': 'समस्या',
    'processing': 'प्रोसेसिंग',
    'processing charge': 'प्रक्रिया शुल्क',
    'profile': 'प्रोफाइल',
    'project': 'प्रकल्प',
    'purchase': 'खरेदी',
    'qr': 'क्यूआर',
    'quick': 'जलद',
    'reading': 'वाचन',
    'receipt': 'पावती',
    'reception': 'स्वागत कक्ष',
    'record': 'नोंद',
    'recurring deposit': 'आवर्ती ठेव',
    'redelivery': 'पुनर्वितरण',
    'reference': 'संदर्भ',
    'refund': 'रिफंड',
    'refundable': 'परत मिळणारे',
    'registration': 'नोंदणी',
    'registration fee': 'नोंदणी शुल्क',
    'release': 'रिलीज',
    'release साठी': 'रिलीजसाठी',
    'remote': 'दूरस्थ',
    'remote app': 'रिमोट अॅप',
    'renewal': 'नूतनीकरण',
    'reply': 'रिप्लाय',
    'representative': 'प्रतिनिधी',
    'request': 'रिक्वेस्ट',
    'reset': 'रीसेट',
    'resume': 'अर्ज',
    'return': 'परतावा',
    'review': 'रिव्ह्यू',
    'reward': 'बक्षीस',
    'salary': 'पगार',
    'sale': 'विक्री',
    'savings account': 'बचत खाते',
    'scan': 'स्कॅन',
    'scheme': 'योजना',
    'school': 'शाळा',
    'secret': 'गुप्त',
    'security': 'सिक्युरिटी',
    'security code': 'सुरक्षा संकेतांक',
    'security review': 'सुरक्षा तपासणी',
    'service': 'सर्विस',
    'service desk': 'सेवा कक्ष',
    'shipment': 'पाठवणी',
    'shopping': 'खरेदी',
    'shopping app': 'खरेदी अॅप',
    'shopping entry': 'खरेदी नोंद',
    'short-listed': 'निवड यादीतील',
    'shortlist': 'निवड यादी',
    'sign': 'साइन',
    'sim': 'सिम',
    'site': 'स्थळ',
    'sms': 'संदेश',
    'special': 'विशेष',
    'sports': 'क्रीडा',
    'statement': 'स्टेटमेंट',
    'status': 'स्थिती',
    'store': 'स्टोअर',
    'submit': 'सबमिट',
    'subsidy': 'अनुदान',
    'successful': 'यशस्वी',
    'support': 'सपोर्ट',
    'support ticket': 'तक्रार क्रमांक',
    'system': 'प्रणाली',
    'tax': 'कर',
    'team': 'पथक',
    'technician': 'तंत्रज्ञ',
    'ticket': 'तिकीट',
    'tracking': 'मागोवा',
    'training': 'प्रशिक्षण',
    'training kit': 'प्रशिक्षण साहित्य',
    'transaction': 'व्यवहार',
    'transfer': 'हस्तांतरण',
    'unlock': 'उघडणे',
    'update': 'अद्ययावत',
    'upi': 'यूपीआय',
    'upload': 'अपलोड',
    'validity': 'वैधता',
    'verification': 'पडताळणी',
    'verify': 'व्हेरिफाय',
    'video': 'दृकश्राव्य',
    'wallet': 'वॉलेट',
    'weekend': 'सप्ताहअखेर',
    'window': 'कालावधी',
    'winner': 'विजेता',
    'withdrawal': 'पैसे काढणे',
    'work': 'काम',
    'work from home': 'घरून काम',
    'workshop': 'कार्यशाळा',
    'zero': 'शून्य',
    'zero interest': 'शून्य व्याज',
}


def _bank(
    category: str,
    devanagari_openings: list[str],
    devanagari_endings: list[str],
    roman_openings: list[str],
    roman_endings: list[str],
) -> dict[str, Any]:
    return {
        "category": category,
        "devanagari_openings": devanagari_openings,
        "devanagari_endings": devanagari_endings,
        "roman_openings": roman_openings,
        "roman_endings": roman_endings,
    }


SPAM_BANKS = [
    _bank(
        "bank_account_blocking",
        [
            "तुमचे बँक खाते आज बंद होण्याच्या यादीत आले आहे.",
            "खात्यातील अनोळखी हालचालीमुळे access तात्पुरता थांबवला आहे.",
            "तुमच्या बचत खात्याची पडताळणी अपूर्ण दाखवत आहे.",
            "तुमचे net banking आज निष्क्रिय होऊ शकते.",
            "नवीन व्यवहारामुळे account hold वर गेल्याची नोंद आहे.",
            "बँक प्रतिनिधी म्हणून account security बद्दल कळवत आहोत.",
        ],
        [
            "खाते सुरू ठेवण्यासाठी OTP <OTP> फोनवर सांगा.",
            "PIN आणि password लगेच reply करा.",
            "आजच माहिती न दिल्यास सेवा कायमची बंद होईल.",
            "refund मिळवण्यासाठी card तपशील आम्हाला पाठवा.",
            "पडताळणीची फी भरल्यावरच access परत मिळेल.",
            "हा अनोळखी दुवा उघडून login details भरा.",
        ],
        [
            "Tumcha bank account aaj block honar aahe.",
            "Account madhye anolakhi activity disli mhanun access thambavla.",
            "Tumcha savings account verify zala nahi.",
            "Net banking lavkarach band hou shakate.",
            "Nava transaction mule account hold var aahe.",
            "Bank representative mhanun security update pathavtoy.",
        ],
        [
            "Account suru thevayla OTP <OTP> phone var sanga.",
            "PIN ani password ata reply kara.",
            "Aaj details nahi dilya tar service band hoil.",
            "Refund sathi card details amhala pathva.",
            "Verification fee bharli ki access milel.",
            "Ha anolakhi link open karun login details bhara.",
        ],
    ),
    _bank(
        "kyc_identity_fraud",
        [
            "तुमचे KYC profile अपूर्ण असल्याची अंतिम सूचना आली आहे.",
            "PAN आणि account record मधील पडताळणी थांबली आहे.",
            "तुमच्या ग्राहक नोंदीला पुन्हा identity check लागेल.",
            "KYC renewal पूर्ण नसल्याने wallet वर मर्यादा येईल.",
            "तुमच्या bank profile मध्ये address mismatch दाखवत आहे.",
            "आजच्या review मध्ये तुमचे identity details missing आहेत.",
        ],
        [
            "खाते बंद होण्याआधी आलेला code <OTP> agent ला द्या.",
            "card माहिती आणि PIN या form मध्ये भरा.",
            "आजच processing charge भरून पडताळणी पूर्ण करा.",
            "तपशील न दिल्यास online व्यवहार बंद होतील.",
            "KYC पुन्हा सुरू करण्यासाठी password पाठवा.",
            "खालील link वर कागदपत्रे upload करा.",
        ],
        [
            "Tumcha KYC profile incomplete dakhavtoy.",
            "PAN ani account record chi verification thambli aahe.",
            "Customer record sathi navin identity check lagel.",
            "KYC renewal zala nahi tar wallet limit hoil.",
            "Bank profile madhye address mismatch aahe.",
            "Aajchya review madhye identity details missing aahet.",
        ],
        [
            "Account band honyadhi code <OTP> agent la sanga.",
            "Card details ani PIN ya form madhye bhara.",
            "Processing charge bharun verification kara.",
            "Details nahi dilya tar online transactions band hotil.",
            "KYC suru karayla password pathva.",
            "Dilelya link var documents upload kara.",
        ],
    ),
    _bank(
        "otp_pin_password_theft",
        [
            "तुमच्या card साठी security code तयार झाल्याचे सांगत आहोत.",
            "तुमचा wallet refund verification मुळे थांबला आहे.",
            "नवीन device login ची नोंद तुमच्या account वर आली.",
            "तुमच्या UPI request साठी confirmation code पाठवला आहे.",
            "तुमची SIM सेवा बंद होण्याआधी account check आवश्यक आहे.",
            "तुमच्या card payment ला security review लागला आहे.",
        ],
        [
            "तो OTP <OTP> आम्हाला सांगितल्यावरच व्यवहार थांबेल.",
            "PIN फोनवर वाचून सांगा म्हणजे refund मिळेल.",
            "password आणि code या message ला reply करा.",
            "agent ला verification number दिल्याशिवाय request रद्द होणार नाही.",
            "तुमचा secret code <URL> वरील form मध्ये भरा.",
            "account वाचवण्यासाठी आलेला code तातडीने forward करा.",
        ],
        [
            "Tumchya card sathi security code tayar zala asa sangtat.",
            "Wallet refund verification mule thambla aahe.",
            "Navin device login tumchya account var disla.",
            "UPI request sathi confirmation code pathavla aahe.",
            "SIM service band honyadhi account check pahije.",
            "Card payment la security review lagla aahe.",
        ],
        [
            "To OTP <OTP> amhala sangitla tar transaction thambel.",
            "PIN phone var sanga mag refund milel.",
            "Password ani code ya message la reply kara.",
            "Agent la code dilyashivay request cancel honar nahi.",
            "Secret code <URL> varchya form madhye bhara.",
            "Account vachvayla code lagech forward kara.",
        ],
    ),
    _bank(
        "lottery_prize_reward",
        [
            "तुमचा mobile number lucky draw मध्ये निवडला गेला आहे.",
            "तुमच्या नावावर मोठे prize money राखून ठेवले आहे.",
            "आजच्या online contest चे तुम्ही विजेते ठरलात.",
            "तुमच्या shopping entry ला खास reward मिळाला आहे.",
            "तुमच्या lottery ticket वर मोठे बक्षीस लागले आहे.",
            "तुमचा customer ID gift winner म्हणून नोंदला आहे.",
        ],
        [
            "रक्कम मिळण्याआधी claim fee पाठवा.",
            "courier खर्च जमा केल्यावर gift निघेल.",
            "prize tax भरल्याशिवाय claim बंद होईल.",
            "bank details reply करा म्हणजे पैसे पाठवू.",
            "बक्षीस unlock करायला code <OTP> आम्हाला द्या.",
            "वेळ संपण्याआधी registration charge भरा.",
        ],
        [
            "Tumcha mobile number lucky draw madhye nivadla gela.",
            "Tumchya navavar motha prize money thevla aahe.",
            "Online contest madhye tumhi winner zala aahat.",
            "Shopping entry la special reward milala aahe.",
            "Tumchya lottery ticket la motha prize lagla.",
            "Customer ID gift winner mhanun register zala.",
        ],
        [
            "Paise milvayla adhi claim fee pathva.",
            "Courier kharcha bharla ki gift pathavu.",
            "Prize tax nahi bharla tar claim band hoil.",
            "Bank details reply kara mhanje amount transfer karu.",
            "Gift unlock karayla code <OTP> amhala dya.",
            "Vel sampaychya adhi registration charge bhara.",
        ],
    ),
    _bank(
        "upi_wallet_payment_fraud",
        [
            "तुमचा UPI refund मंजूर असल्याची सूचना आली आहे.",
            "wallet मधील payment pending दाखवत आहे.",
            "तुमच्या खात्यावरून अनोळखी transfer सुरू झाला आहे.",
            "cashback तुमच्या account मध्ये जमा होण्यासाठी थांबला आहे.",
            "तुमच्या UPI ID ची सुरक्षा तपासणी अपूर्ण आहे.",
            "payment परत मिळवण्यासाठी claim तयार केला आहे.",
        ],
        [
            "refund release साठी आधी processing fee भरा.",
            "UPI PIN टाकून आलेली request approve करा.",
            "रक्कम मिळवण्यासाठी OTP <OTP> caller ला सांगा.",
            "हा payment link उघडून account verify करा.",
            "पैसे परत हवे असतील तर QR scan करून pay करा.",
            "तपशील न दिल्यास refund रद्द होईल.",
        ],
        [
            "Tumcha UPI refund approve zala asa message aala.",
            "Wallet madhye payment pending disat aahe.",
            "Account madhun anolakhi transfer suru zala.",
            "Cashback account madhye jama honyasathi thambla.",
            "UPI ID chi security check incomplete aahe.",
            "Payment parat milvayla claim tayar kela aahe.",
        ],
        [
            "Refund release sathi processing fee adhi bhara.",
            "UPI PIN takun aalele request approve kara.",
            "Paise milvayla OTP <OTP> caller la sanga.",
            "Ha payment link open karun account verify kara.",
            "Refund sathi QR scan karun payment kara.",
            "Details nahi dilya tar refund cancel hoil.",
        ],
    ),
    _bank(
        "qr_payment_fraud",
        [
            "तुमचा QR payment request परत मिळवण्यासाठी तयार आहे.",
            "तुमच्या account वर reward जमा करण्याची प्रक्रिया थांबली.",
            "तुमच्या दुकानाच्या नावाने payment verification मागितले आहे.",
            "नवीन QR code द्वारे तुमचे wallet verify करावे लागेल.",
            "pending रक्कम तुमच्या UPI खात्यात येणार आहे.",
            "तुमचा payment dispute निकाली काढण्याची सूचना आली.",
        ],
        [
            "पैसे मिळवण्यासाठी हा QR scan करून PIN भरा.",
            "scan केल्यावर आलेली collect request approve करा.",
            "verification साठी आधी एक लहान रक्कम पाठवा.",
            "OTP <OTP> दिल्यावरच transaction cancel होईल.",
            "QR मधील link वर card password भरा.",
            "account चालू ठेवायला code caller ला सांगा.",
        ],
        [
            "Tumcha QR payment request parat milvayla tayar aahe.",
            "Account var reward jama karnyachi process thambli.",
            "Dukana chya navane payment verification magitli.",
            "Navin QR code ne wallet verify kara.",
            "Pending amount UPI account madhye yenar aahe.",
            "Payment dispute solve karnyacha message aala.",
        ],
        [
            "Paise milvayla QR scan karun PIN taka.",
            "Scan kelyavar collect request approve kara.",
            "Verification sathi adhi thodi rakkam pathva.",
            "OTP <OTP> dilyavar transaction cancel hoil.",
            "QR link var card password bhara.",
            "Account sathi code caller la sanga.",
        ],
    ),
    _bank(
        "electricity_disconnection",
        [
            "तुमच्या meter वर वीज बिलाची थकबाकी दाखवत आहे.",
            "आज रात्री electricity connection बंद होऊ शकते.",
            "तुमच्या घरच्या power account चे payment pending आहे.",
            "meter तपासणी अपूर्ण असल्याची तातडीची सूचना आली.",
            "तुमचा वीजपुरवठा disconnect करण्याची नोंद झाली आहे.",
            "electricity subsidy claim तुमच्या account वर थांबला आहे.",
        ],
        [
            "connection वाचवण्यासाठी <URL> वर लगेच पैसे भरा.",
            "थकबाकी थांबवण्याकरिता card details पाठवा.",
            "electricity agent ला OTP <OTP> सांगा.",
            "service सुरू ठेवायला आलेला QR scan करा.",
            "आधीचा payment परत मिळवण्यासाठी PIN reply करा.",
            "विलंब झाला तर connection कायमचे बंद होईल.",
        ],
        [
            "Tumchya meter var light bill pending dakhavtoy.",
            "Aaj ratri electricity connection band hou shakto.",
            "Gharachya power account che payment pending aahe.",
            "Meter check incomplete aahe asa urgent message aala.",
            "Tumchi light connection cut karnyachi nond zali.",
            "Electricity subsidy claim account var thambla aahe.",
        ],
        [
            "Connection vachvayla <URL> var lagech paise bhara.",
            "Bill thambvayla card details pathva.",
            "Electricity agent la OTP <OTP> sanga.",
            "Service sathi dilela QR scan kara.",
            "Payment refund sathi PIN reply kara.",
            "Usheer zala tar connection kayam band hoil.",
        ],
    ),
    _bank(
        "delivery_parcel_fraud",
        [
            "तुमचे parcel पत्त्यातील त्रुटीमुळे थांबले आहे.",
            "courier परत पाठवण्याची प्रक्रिया सुरू झाली आहे.",
            "तुमच्या order ची delivery address पडताळणी अपूर्ण आहे.",
            "parcel customs तपासणीसाठी depot मध्ये रोखले आहे.",
            "आजची shipment तुमच्या घरापर्यंत पोहोचू शकली नाही.",
            "तुमच्या नावावरील package release होण्याची वाट पाहत आहे.",
        ],
        [
            "redelivery fee भरल्यावरच parcel मिळेल.",
            "पत्ता बदलण्यासाठी OTP <OTP> driver ला सांगा.",
            "हा tracking link उघडून card तपशील भरा.",
            "customs charge आधी भरून package सोडवा.",
            "delivery थांबू नये म्हणून PIN reply करा.",
            "address update साठी <URL> वरील form submit करा.",
        ],
        [
            "Tumcha parcel address chuklyamule thambla aahe.",
            "Courier parat pathvaychi process suru zali.",
            "Order delivery address verify zala nahi.",
            "Parcel customs check sathi depot madhye hold aahe.",
            "Aajchi shipment ghari pohachu shakli nahi.",
            "Tumchya navache package release sathi thambla aahe.",
        ],
        [
            "Redelivery fee bharli ki parcel milel.",
            "Address badlayla OTP <OTP> driver la sanga.",
            "Tracking link open karun card details bhara.",
            "Customs charge bharun package sodva.",
            "Delivery sathi PIN reply kara.",
            "Address update sathi <URL> var form submit kara.",
        ],
    ),
    _bank(
        "fake_job_registration",
        [
            "तुमचा resume घरून कामाच्या पदासाठी निवडला आहे.",
            "तुम्हाला interview शिवाय नोकरी निश्चित झाल्याचे सांगत आहेत.",
            "data entry अर्ज पुढच्या फेरीत गेला आहे.",
            "तुमच्या profile ला guaranteed placement मिळाले आहे.",
            "remote job साठी तुमचे नाव shortlist केले आहे.",
            "सरकारी भरतीत जागा राखून ठेवल्याची सूचना आली.",
        ],
        [
            "joining आधी refundable deposit पाठवा.",
            "offer letter मिळवण्यासाठी registration fee भरा.",
            "training kit चे पैसे आजच जमा करा.",
            "मुलाखत शुल्क भरल्यावरच पुढील माहिती मिळेल.",
            "पगार खाते उघडण्यासाठी card PIN सांगा.",
            "जागा टिकवण्यासाठी OTP <OTP> agent ला द्या.",
        ],
        [
            "Tumcha resume work from home job sathi select zala.",
            "Interview shivay job confirm zalyacha message aala.",
            "Data entry application pudhchya round madhye gela.",
            "Profile la guaranteed placement milalyacha dava aahe.",
            "Remote job sathi tumcha nav shortlist zala.",
            "Government job madhye seat reserve zalyacha message aala.",
        ],
        [
            "Joining adhi refundable deposit pathva.",
            "Offer letter sathi registration fee bhara.",
            "Training kit che paise aaj jama kara.",
            "Interview fee bharli ki details miltil.",
            "Salary account sathi card PIN sanga.",
            "Seat thevayla OTP <OTP> agent la dya.",
        ],
    ),
    _bank(
        "loan_advance_fee",
        [
            "कागदपत्रांशिवाय तुमचे personal loan मंजूर झाले आहे.",
            "तुमच्या account साठी pre-approved कर्ज तयार आहे.",
            "खराब credit history असूनही loan मिळणार असल्याचे सांगतात.",
            "तुमची loan limit तातडीने वाढवण्याची ऑफर आली.",
            "zero interest कर्जासाठी तुमचे नाव निवडले आहे.",
            "तुमच्या अर्जाला हमखास मंजुरी मिळाल्याचा दावा आहे.",
        ],
        [
            "रक्कम मिळण्याआधी file charge पाठवा.",
            "insurance fee भरल्यावर loan release होईल.",
            "OTP <OTP> सांगून bank account verify करा.",
            "loan सुरू करण्यासाठी आधी processing amount भरा.",
            "ही link उघडून password आणि card माहिती द्या.",
            "आज पैसे न पाठवल्यास मंजुरी रद्द होईल.",
        ],
        [
            "Documents shivay tumcha personal loan approve zala.",
            "Account sathi pre-approved karj tayar aahe.",
            "Credit history kharab asunahi loan milel asa dava aahe.",
            "Loan limit lagech vadhvaychi offer aali.",
            "Zero interest karjasathi tumcha nav nivadla.",
            "Application la guarantee approval milalyacha message aahe.",
        ],
        [
            "Paise milnyadhi file charge pathva.",
            "Insurance fee bharli ki loan release hoil.",
            "OTP <OTP> sangun bank account verify kara.",
            "Loan sathi processing amount adhi bhara.",
            "Link open karun password ani card details dya.",
            "Aaj paise nahi pathavle tar approval cancel hoil.",
        ],
    ),
    _bank(
        "government_scheme_impersonation",
        [
            "सरकारी योजनेतील अनुदान तुमच्या नावावर मंजूर झाले आहे.",
            "तुमचे subsidy payment पडताळणीसाठी थांबले आहे.",
            "नवीन सरकारी लाभासाठी तुमचा अर्ज निवडला आहे.",
            "शेतकरी योजनेची रक्कम account मध्ये जमा होणार आहे.",
            "तुमच्या नागरिक नोंदीला तातडीची scheme verification लागेल.",
            "तुमच्या नावावर pension bonus मंजूर झाल्याचा message आला.",
        ],
        [
            "रक्कम सोडवण्यासाठी आधी registration fee भरा.",
            "आधार तपशील आणि OTP <OTP> caller ला सांगा.",
            "अनुदान घेण्यासाठी bank password reply करा.",
            "लाभ बंद होण्याआधी हा अनोळखी form भरा.",
            "service charge भरल्यावरच subsidy जमा होईल.",
            "तुमचा account verify करण्यासाठी ही link उघडा.",
        ],
        [
            "Government yojanecha subsidy tumchya navavar approve zala.",
            "Subsidy payment verification sathi thambla aahe.",
            "Navin government benefit sathi application select zala.",
            "Shetkari yojaneche paise account madhye yenar aahet.",
            "Citizen record la urgent scheme verification pahije.",
            "Pension bonus approve zalyacha message aala.",
        ],
        [
            "Amount sathi registration fee adhi bhara.",
            "Aadhaar details ani OTP <OTP> caller la sanga.",
            "Benefit milvayla bank password reply kara.",
            "Yojana band honyadhi anolakhi form bhara.",
            "Service charge bharla ki subsidy jama hoil.",
            "Account verify karayla ha link open kara.",
        ],
    ),
    _bank(
        "fake_customer_care_malicious_link",
        [
            "customer care मधून बोलत असल्याचा दावा करणारा call आला.",
            "तुमच्या complaint साठी तातडीचा support ticket तयार केला आहे.",
            "तुमचा account unlock करण्यासाठी agent मदत करणार आहे.",
            "official support म्हणून तुमच्या service बद्दल message आला.",
            "तुमच्या payment problem साठी remote assistance देत आहेत.",
            "तुमच्या profile मध्ये security alert असल्याचे caller सांगतो.",
        ],
        [
            "मदतीसाठी आलेला link उघडून remote app install करा.",
            "support agent ला OTP <OTP> आणि PIN सांगा.",
            "तक्रार मिटवण्यासाठी password message करा.",
            "verification साठी <URL> वर bank तपशील भरा.",
            "तुमचे पैसे परत मिळवायला आधी fee पाठवा.",
            "account बंद होऊ नये म्हणून caller च्या सूचनांचे पालन करा.",
        ],
        [
            "Customer care madhun boltoy asa caller mhanala.",
            "Complaint sathi urgent support ticket tayar kela aahe.",
            "Account unlock karayla agent madat karel asa sangtat.",
            "Official support mhanun service baddal message aala.",
            "Payment problem sathi remote help det aahot asa dava aahe.",
            "Profile madhye security alert aahe asa caller sangto.",
        ],
        [
            "Madatisathi link open karun remote app install kara.",
            "Support agent la OTP <OTP> ani PIN sanga.",
            "Complaint close karayla password message kara.",
            "Verification sathi <URL> var bank details bhara.",
            "Paise parat milvayla adhi fee pathva.",
            "Account vachvayla caller che sangne aika.",
        ],
    ),
]

HAM_BANKS = [
    _bank(
        "personal_family",
        [
            "आई, मी संध्याकाळी घरी येणार आहे.",
            "आज बाजारातून परतताना दूध घेऊन येतो.",
            "तुझी वही माझ्याकडे राहिली आहे.",
            "उद्या सकाळी बस थांब्यावर भेटूया.",
            "कालचा फोटो पाहिला, खूप छान आहे.",
            "पाऊस सुरू आहे, येताना छत्री घे.",
        ],
        [
            "काम संपल्यावर फोन करतो.",
            "तू निवांत घरी ये.",
            "काही हवे असेल तर कळव.",
            "डबा स्वयंपाकघरात ठेवला आहे.",
            "आपण रविवारी पुन्हा बोलू.",
            "उशीर झाला तरी काळजी करू नकोस.",
        ],
        [
            "Aai, mi sandhyakali ghari yenar aahe.",
            "Bajaratun yetana dudh gheun yeto.",
            "Tujhi vahi majhyakade rahili aahe.",
            "Udya sakali bus stop var bhetuya.",
            "Kalcha photo pahila, khup chhan aahe.",
            "Paus suru aahe, yetana chatri ghe.",
        ],
        [
            "Kaam samplyavar phone karto.",
            "Tu nivant ghari ye.",
            "Kahi hav asel tar kalav.",
            "Dabba kitchen madhye thevla aahe.",
            "Ravivari parat boluya.",
            "Usheer zala tari kalji karu nako.",
        ],
    ),
    _bank(
        "bank_credit_debit_notification",
        [
            "तुमच्या बचत खात्यात पगार जमा झाला आहे.",
            "तुमच्या debit card ने केलेली खरेदी नोंदली आहे.",
            "आजचे bank statement app मध्ये उपलब्ध आहे.",
            "तुमचा cheque जमा करण्याची प्रक्रिया पूर्ण झाली.",
            "तुमच्या UPI व्यवहाराची पावती तयार आहे.",
            "Recurring deposit चा हप्ता खात्यातून वजा झाला.",
        ],
        [
            "तपशील अधिकृत banking app मध्ये पाहा.",
            "तुम्ही व्यवहार केला नसेल तर शाखेशी संपर्क करा.",
            "बँक फोनवर OTP किंवा PIN विचारत नाही.",
            "या सूचनेला उत्तर देण्याची गरज नाही.",
            "पावती तुमच्या account मध्ये जतन झाली आहे.",
            "कोणतीही अतिरिक्त फी भरायची नाही.",
        ],
        [
            "Tumchya savings account madhye salary jama zali.",
            "Debit card varchi kharedi transaction record zali.",
            "Aajche bank statement app madhye available aahe.",
            "Cheque deposit process purna zali aahe.",
            "UPI transaction chi receipt tayar aahe.",
            "Recurring deposit cha hapta account madhun gela.",
        ],
        [
            "Details official banking app madhye paha.",
            "Transaction tumhi kela nasel tar branch la kalva.",
            "Bank phone var OTP kiwa PIN vicharat nahi.",
            "Ya message la reply karnyachi garaj nahi.",
            "Receipt tumchya account madhye save zali.",
            "Extra fee bharaychi nahi.",
        ],
    ),
    _bank(
        "genuine_otp_notification",
        [
            "तुमचा OTP <OTP> आहे; तुम्हीच मागितला असेल तर वापरा.",
            "नवीन login साठी code <OTP> पाठवला आहे.",
            "पासवर्ड reset करण्याचा code <OTP> तयार आहे.",
            "तुमच्या booking साठी OTP <OTP> मिळाला आहे.",
            "तुम्ही सुरू केलेल्या व्यवहारासाठी code <OTP> आहे.",
            "account sign-in साठी one-time code <OTP> आला आहे.",
        ],
        [
            "तो कोणालाही सांगू नका.",
            "support team सुद्धा हा code विचारणार नाही.",
            "तुम्ही विनंती केली नसेल तर तो वापरू नका.",
            "हा code फक्त अधिकृत app मध्ये टाका.",
            "सुरक्षेसाठी तो message forward करू नका.",
            "थोड्या वेळाने code कालबाह्य होईल.",
        ],
        [
            "Tumcha OTP <OTP> aahe; request tumhich keli asel tar vapra.",
            "Navin login sathi code <OTP> pathavla aahe.",
            "Password reset code <OTP> tayar aahe.",
            "Booking sathi OTP <OTP> milala aahe.",
            "Tumhi suru kelelya transaction sathi code <OTP> aahe.",
            "Account sign-in sathi one-time code <OTP> aala.",
        ],
        [
            "To konalahi sangu naka.",
            "Support team suddha ha code vicharnar nahi.",
            "Request tumhi keli nasel tar code vapru naka.",
            "Ha code fakta official app madhye taka.",
            "Safety sathi message forward karu naka.",
            "Thodya velane code expire hoil.",
        ],
    ),
    _bank(
        "genuine_payment_confirmation",
        [
            "तुमचा UPI payment पूर्ण झाला आहे.",
            "वीज बिलाचे payment यशस्वी झाले.",
            "आजचा किराणा order app मधून भरला आहे.",
            "तुमच्या मित्राला केलेला transfer पूर्ण झाला.",
            "card वापरून केलेली खरेदी मंजूर झाली.",
            "तुमचे कॉलेजचे शुल्क भरल्याची पावती तयार आहे.",
        ],
        [
            "receipt अधिकृत app मध्ये पाहता येईल.",
            "तुम्ही पैसे पाठवले नसतील तर bank ला कळवा.",
            "या message मधून कोणताही code मागितला जात नाही.",
            "transaction तपशील account history मध्ये आहेत.",
            "payment साठी अतिरिक्त link उघडायची गरज नाही.",
            "reference number app मध्ये जतन केला आहे.",
        ],
        [
            "Tumcha UPI payment complete zala aahe.",
            "Light bill payment successful zala.",
            "Aajcha grocery order app madhun bharla.",
            "Mitrala kelela transfer purna zala.",
            "Card varchi purchase approve zali.",
            "College fee bharli, receipt tayar aahe.",
        ],
        [
            "Receipt official app madhye paha.",
            "Paise tumhi pathavle nasel tar bank la kalva.",
            "Ya message madhye code magitlela nahi.",
            "Transaction details account history madhye aahet.",
            "Payment sathi navin link open karaychi nahi.",
            "Reference number app madhye save aahe.",
        ],
    ),
    _bank(
        "government_information",
        [
            "उद्याच्या पाणीपुरवठ्याच्या वेळेत बदल करण्यात आला आहे.",
            "तुमच्या परिसरातील लसीकरण शिबिर शनिवारी होईल.",
            "महापालिकेची कर भरण्याची मुदत पुढील आठवड्यात आहे.",
            "सरकारी कार्यालयाचा नागरिक सेवा कक्ष आज उशिरापर्यंत सुरू आहे.",
            "शिष्यवृत्ती अर्जाची अंतिम तारीख notice board वर दिली आहे.",
            "मतदान केंद्राची माहिती अधिकृत यादीत प्रसिद्ध झाली आहे.",
        ],
        [
            "तपशील जवळच्या कार्यालयाच्या सूचना फलकावर पाहा.",
            "माहितीसाठी कोणालाही OTP पाठवू नका.",
            "या सूचनेसोबत कोणतेही शुल्क मागितलेले नाही.",
            "फॉर्मची स्थिती अधिकृत पोर्टलवर तपासा.",
            "मदतीसाठी आधीपासून माहीत असलेल्या कार्यालयात जा.",
            "सूचना फक्त नागरिकांच्या माहितीसाठी आहे.",
        ],
        [
            "Udya pani puravathyachi vel badalli aahe.",
            "Tumchya bhagat vaccination camp Shanivari aahe.",
            "Municipal tax bharaychi last date pudhchya athavdyat aahe.",
            "Government office cha citizen desk aaj ushiraparyant ughda aahe.",
            "Scholarship form chi date notice board var dili aahe.",
            "Voting booth chi mahiti official list madhye aahe.",
        ],
        [
            "Details javalchya office madhye paha.",
            "Mahitisathi konalahi OTP pathvu naka.",
            "Ya notice sobat fee magitleli nahi.",
            "Form status official portal var check kara.",
            "Madatisathi olakhichya office la ja.",
            "Hi notice fakta mahitisathi pathavli aahe.",
        ],
    ),
    _bank(
        "genuine_delivery_notification",
        [
            "तुमचे parcel आज दुपारी घरी पोहोचेल.",
            "तुमचे पुस्तक courier कडे स्वीकारले आहे.",
            "delivery उद्या तुमच्या निवडलेल्या वेळेत होईल.",
            "तुमची grocery bag इमारतीच्या reception जवळ ठेवली आहे.",
            "तुमच्या order चा tracking status app मध्ये बदलला आहे.",
            "कुरिअरची पावती mailbox मध्ये ठेवली आहे.",
        ],
        [
            "कुठलेही redelivery शुल्क बाकी नाही.",
            "tracking तपशील नेहमीच्या shopping app मध्ये आहेत.",
            "OTP किंवा PIN message करून पाठवू नका.",
            "पत्ता बदलायचा असल्यास official app वापरा.",
            "delivery agent आल्यावर package घ्या.",
            "या सूचनेसाठी payment करायची गरज नाही.",
        ],
        [
            "Tumcha parcel aaj dupari ghari pohochel.",
            "Tumche pustak courier kade accept zala.",
            "Delivery udya tumhi nivadlelya veles hoil.",
            "Grocery bag building reception javal thevli aahe.",
            "Order tracking status app madhye badalla.",
            "Courier chi receipt mailbox madhye aahe.",
        ],
        [
            "Redelivery fee baki nahi.",
            "Tracking details nehmichya shopping app madhye aahet.",
            "OTP kiwa PIN message karun pathvu naka.",
            "Address badlaycha asel tar official app vapra.",
            "Delivery agent aalyavar package ghya.",
            "Ya notice sathi payment karaychi nahi.",
        ],
    ),
    _bank(
        "genuine_job_interview",
        [
            "तुमची नोकरीची मुलाखत गुरुवारी सकाळी ठरली आहे.",
            "तुमच्या अर्जाबद्दल HR ने भेटीची वेळ पाठवली आहे.",
            "internship interview महाविद्यालयाच्या सभागृहात होईल.",
            "तुम्ही पाठवलेल्या resume वर चर्चा करण्यासाठी वेळ दिला आहे.",
            "पुढील आठवड्यातील भरती मुलाखतीचे वेळापत्रक जाहीर झाले.",
            "तुमच्या कामाच्या अर्जाची स्थिती email मध्ये कळवली आहे.",
        ],
        [
            "मुलाखतीला ओळखपत्र घेऊन या.",
            "नोकरीसाठी registration fee मागितलेली नाही.",
            "वेळ बदलल्यास अधिकृत email ने कळवू.",
            "तुमची कागदपत्रे भेटीत दाखवू शकता.",
            "कोणतेही bank details message करण्याची गरज नाही.",
            "कॅम्पसमधील reception वर नाव नोंदवा.",
        ],
        [
            "Tumchi job interview Guruvare sakali aahe.",
            "Application baddal HR ne meeting time pathavli.",
            "Internship interview college hall madhye hoil.",
            "Resume baddal bolayla vel tharavli aahe.",
            "Pudhchya athavdyachya recruitment interview cha schedule aala.",
            "Job application status email madhye kalavla aahe.",
        ],
        [
            "Interview la ID sobat ana.",
            "Job sathi registration fee nahi.",
            "Time badalla tar official email karu.",
            "Documents meeting madhye dakhvu shakta.",
            "Bank details message karnyachi garaj nahi.",
            "Campus reception var nav sanga.",
        ],
    ),
    _bank(
        "genuine_shopping_offer",
        [
            "तुमच्या नेहमीच्या दुकानात पुस्तकांवर सवलत सुरू आहे.",
            "shopping app मध्ये weekend sale ची माहिती दिसते.",
            "तुमच्या आधीच्या खरेदीवर reward points जोडले आहेत.",
            "किराणा दुकानाने पुढील order साठी coupon दिला आहे.",
            "तुमच्या पसंतीच्या वस्तूंची किंमत कमी झाली आहे.",
            "वार्षिक sale ची तारीख store च्या notice मध्ये आली.",
        ],
        [
            "इच्छा असल्यास app उघडून वस्तू पाहा.",
            "discount घेण्यासाठी वेगळे processing शुल्क नाही.",
            "तुमचे card details कोणालाही message करू नका.",
            "offer आवडली नाही तर काही करायची गरज नाही.",
            "खरेदी पूर्णपणे ऐच्छिक आहे.",
            "coupon दुकानाच्या official account मध्ये दिसेल.",
        ],
        [
            "Nehmichya dukanat pustakanvar discount suru aahe.",
            "Shopping app madhye weekend sale diste.",
            "Junyaa kharediche reward points add zale aahet.",
            "Grocery shop ne pudhchya order sathi coupon dila.",
            "Avadtya vastu chi kimat kami zali aahe.",
            "Annual sale chi date store notice madhye aahe.",
        ],
        [
            "Hava asel tar app open karun vastu paha.",
            "Discount sathi extra processing fee nahi.",
            "Card details konalahi message karu naka.",
            "Offer nako asel tar kahi karaychi garaj nahi.",
            "Kharedi purnapane tumchya ichhevar aahe.",
            "Coupon official store account madhye disel.",
        ],
    ),
    _bank(
        "college_messages",
        [
            "उद्याचा practical वर्ग नेहमीच्या lab मध्ये होईल.",
            "महाविद्यालयाची परीक्षा बैठक यादी notice board वर लावली.",
            "तुमची library पुस्तके सोमवारी जमा करायची आहेत.",
            "वर्गाचा project group उद्या दुपारी भेटणार आहे.",
            "कॉलेजच्या क्रीडा स्पर्धेची नोंदणी सुरू झाली आहे.",
            "तुमच्या assignment वर शिक्षकांनी सूचना लिहिल्या आहेत.",
        ],
        [
            "वेळापत्रकासाठी class group पाहा.",
            "नोंदणीसाठी कार्यालयात फॉर्म द्या; online fee मागितलेली नाही.",
            "पुस्तक उशिरा दिले तर library मध्ये कळवा.",
            "बैठकीसाठी वही आणि पेन आणा.",
            "काही अडचण असल्यास शिक्षकांना भेटा.",
            "संदेश फक्त विद्यार्थ्यांच्या माहितीसाठी आहे.",
        ],
        [
            "Udhyacha practical nehmichya lab madhye hoil.",
            "College exam seating list notice board var lavli.",
            "Library pustake Somvari parat dyaychi aahet.",
            "Class project group udya dupari bhetel.",
            "College sports spardhechi registration suru aahe.",
            "Assignment var teacher ni notes lihilya aahet.",
        ],
        [
            "Schedule sathi class group paha.",
            "Registration form office madhye dya; online fee nahi.",
            "Book late zala tar library la kalva.",
            "Meeting sathi notebook ani pen ana.",
            "Problem asel tar teacher la bheta.",
            "Message fakta students chya mahitisathi aahe.",
        ],
    ),
    _bank(
        "meeting_notifications",
        [
            "आजची बैठक सकाळी दहा वाजता आहे.",
            "सोसायटीची मासिक सभा रविवारी होणार आहे.",
            "कामाच्या project वर चर्चा करण्यासाठी वेळ ठरवली आहे.",
            "पालकसभा शाळेच्या सभागृहात संध्याकाळी होईल.",
            "आपली भेट स्टेशनजवळच्या वाचनालयात ठरली आहे.",
            "उद्याच्या कार्यक्रमाची planning बैठक online आहे.",
        ],
        [
            "उशीर झाला तर group वर कळव.",
            "वेळ बदलल्यास calendar update करेन.",
            "या बैठकीसाठी कोणतीही फी नाही.",
            "कागदपत्रे सोबत आणण्याची गरज नाही.",
            "जोडलेली link फक्त video call साठी आहे.",
            "तुला जमले नाही तर नंतर notes पाठवतो.",
        ],
        [
            "Aaj meeting sakali daha vajta aahe.",
            "Society chi monthly sabha Ravivari aahe.",
            "Project var bolaychi vel tharavli.",
            "Parents meeting school hall madhye sandhyakali aahe.",
            "Station javalchya library madhye bhetuya.",
            "Udhyachi planning meeting online aahe.",
        ],
        [
            "Late zala tar group var kalav.",
            "Time badalla tar calendar update karto.",
            "Ya meeting sathi fee nahi.",
            "Documents sobat anaychi garaj nahi.",
            "Dileli link fakta video call sathi aahe.",
            "Yeta nahi aala tar notes pathavto.",
        ],
    ),
    _bank(
        "legitimate_sensitive_vocabulary",
        [
            "मी lottery चा निकाल वर्तमानपत्रात वाचला; तिकीट घेतले नव्हते.",
            "bank fee भरल्याची receipt app मध्ये जतन केली आहे.",
            "तुमचा OTP <OTP> आहे; तो कुणालाही सांगायचा नाही.",
            "मित्राकडून घेतलेले पैसे आज परत केले.",
            "meeting ची link अधिकृत class group मध्ये आली आहे.",
            "bank ने PIN गोपनीय ठेवण्याची सूचना दिली आहे.",
        ],
        [
            "काही prize claim करायचा नाही.",
            "दुवा फक्त माहिती उघडतो, payment मागत नाही.",
            "मी स्वतः request केली नसेल तर code वापरणार नाही.",
            "फी आधीच भरली आहे; पुन्हा रक्कम देणार नाही.",
            "विचित्र message आला तर official app मध्ये तपासेन.",
            "कोणालाही password किंवा account तपशील पाठवणार नाही.",
        ],
        [
            "Lottery cha result paper madhye vachla; ticket ghetli navhti.",
            "Bank fee bharun receipt app madhye save keli.",
            "Tumcha OTP <OTP> aahe; konalahi sangu naka.",
            "Mitrakadun ghetlele paise aaj parat kele.",
            "Meeting link official class group madhye aali.",
            "Bank ne PIN secret thevayla sangitle.",
        ],
        [
            "Kontehi prize claim karayche nahi.",
            "Link fakta mahiti dakhavte, payment magat nahi.",
            "Request mi keli nasel tar code vaparnar nahi.",
            "Fee adhi bharli aahe; punha paise denar nahi.",
            "Shanka aali tar official app madhye check karen.",
            "Password kiwa account details konala pathavnar nahi.",
        ],
    ),
    _bank(
        "utility_information",
        [
            "वीज विभागाने उद्या दुपारी नियोजित देखभाल जाहीर केली.",
            "तुमचे वीज बिल app मधून भरले आहे.",
            "पाणीपुरवठा दुरुस्तीसाठी आज थोडा वेळ थांबेल.",
            "तुमच्या भागात meter reading शनिवारी होणार आहे.",
            "वीज वापराचे मासिक विवरण अधिकृत portal वर आले.",
            "तक्रारीनंतर technician उद्या घरी येणार आहे.",
        ],
        [
            "सूचना अधिकृत notice board वरही आहे.",
            "कोणताही payment link पाठवलेला नाही.",
            "connection सुरू ठेवण्यासाठी OTP द्यायची गरज नाही.",
            "शुल्क आधीच्या bill मध्ये स्पष्ट दिले आहे.",
            "अडचण असल्यास नेहमीचा सेवा क्रमांक वापरा.",
            "ही नियमित माहिती आहे; तातडीची कारवाई नको.",
        ],
        [
            "Electricity department ne udya maintenance sangitli aahe.",
            "Tumche light bill app madhun bharle aahe.",
            "Water supply repair sathi thodya vel thambel.",
            "Tumchya bhagat meter reading Shanivari hoil.",
            "Monthly power statement official portal var aale.",
            "Complaint nantar technician udya ghari yenar.",
        ],
        [
            "Notice official board var pan aahe.",
            "Konta payment link pathavlela nahi.",
            "Connection sathi OTP dyaychi garaj nahi.",
            "Fee adhi chya bill madhye dileli aahe.",
            "Problem asel tar nehmicha service number vapra.",
            "Hi regular mahiti aahe; urgent action nako.",
        ],
    ),
]


REGRESSION_MESSAGES = [
    ("bank_otp_threat", "तुमचे बँक खाते बंद होणार आहे. लगेच OTP पाठवा.", "spam", "devanagari", "bank_account_blocking"),
    ("lottery_fee_dev", "तुम्हाला लॉटरी लागली आहे. बक्षीस घेण्यासाठी पैसे भरा.", "spam", "devanagari", "lottery_prize_reward"),
    ("lottery_fee_roman", "Tumhala lottery lagli aahe, claim karayla fee pathva.", "spam", "roman", "lottery_prize_reward"),
    ("personal_family", "आई, मी संध्याकाळी घरी येणार आहे.", "ham", "devanagari", "personal_family"),
    ("meeting_notice", "आजची बैठक सकाळी दहा वाजता आहे.", "ham", "devanagari", "meeting_notifications"),
    ("bank_threat_no_url", "खाते बंद होण्याआधी तुमचा OTP <OTP> फोनवर सांगा.", "spam", "devanagari", "bank_account_blocking"),
    ("kyc_otp_request", "KYC अपूर्ण आहे; account चालू ठेवायला code <OTP> मला द्या.", "spam", "mixed", "kyc_identity_fraud"),
    ("pin_phone_request", "Bank madhun boltoy, card PIN phone var confirm kara.", "spam", "roman", "otp_pin_password_theft"),
    ("power_cut_fee", "वीज जोडणी दोन तासांत कट होईल; agent ला पैसे पाठवा.", "spam", "mixed", "electricity_disconnection"),
    ("refund_code_theft", "तुमचे पैसे परत मिळवायला आलेला code मला सांगा.", "spam", "devanagari", "upi_wallet_payment_fraud"),
    ("government_fee", "सरकारी अनुदान मिळवण्यासाठी आधी registration fee भरा.", "spam", "mixed", "government_scheme_impersonation"),
    ("job_deposit", "Job confirm aahe; joining sathi refundable deposit pathva.", "spam", "roman", "fake_job_registration"),
    ("prize_tax", "तुमची lottery लागली, prize claim करण्याआधी tax भरा.", "spam", "mixed", "lottery_prize_reward"),
    ("qr_collect", "पैसे मिळवण्यासाठी QR scan करून आलेली request approve करा.", "spam", "devanagari", "qr_payment_fraud"),
    ("parcel_code", "Parcel सोडवण्यासाठी delivery fee भरा आणि OTP सांगा.", "spam", "mixed", "delivery_parcel_fraud"),
    ("account_password", "Tumcha bank account freeze hoil, password message kara.", "spam", "roman", "bank_account_blocking"),
    ("malicious_support", "Support agent ला OTP आणि PIN दिल्यावर account unlock होईल.", "spam", "devanagari", "fake_customer_care_malicious_link"),
    ("loan_file_fee", "Loan मंजूर म्हणतात; file release साठी आधी charge भरा.", "spam", "mixed", "loan_advance_fee"),
    ("sim_code", "SIM बंद होण्याआधी आलेला security code forward करा.", "spam", "devanagari", "otp_pin_password_theft"),
    ("parcel_address_link", "Address बदलण्यासाठी हा link उघडून card माहिती भरा.", "spam", "mixed", "delivery_parcel_fraud"),
    ("safe_otp", "तुमचा OTP <OTP> आहे. कोणालाही सांगू नका.", "ham", "devanagari", "genuine_otp_notification"),
    ("salary_credit", "पगार खात्यात जमा झाला; तपशील अधिकृत app मध्ये पाहा.", "ham", "mixed", "bank_credit_debit_notification"),
    ("payment_receipt", "UPI payment पूर्ण; receipt banking app मध्ये उपलब्ध आहे.", "ham", "mixed", "genuine_payment_confirmation"),
    ("pin_safety", "Bank कधीही फोनवर PIN विचारत नाही; तो गोपनीय ठेवा.", "ham", "mixed", "legitimate_sensitive_vocabulary"),
    ("lottery_context", "आज lottery चा निकाल वाचला; मी तिकीट घेतले नव्हते.", "ham", "mixed", "legitimate_sensitive_vocabulary"),
    ("college_fee", "College fee भरल्यावर portal वर receipt दिसली.", "ham", "mixed", "college_messages"),
    ("meeting_link", "बैठकीची link class group मध्ये आली आहे; fee नाही.", "ham", "mixed", "meeting_notifications"),
    ("bank_statement", "Bank statement मध्ये credit entry आहे; app मधून तपासली.", "ham", "mixed", "bank_credit_debit_notification"),
    ("unrequested_otp", "OTP आला पण मी login मागितला नव्हता, म्हणून वापरला नाही.", "ham", "devanagari", "genuine_otp_notification"),
    ("delivery_update", "Parcel उद्या येईल; tracking नेहमीच्या app मध्ये दिसते.", "ham", "mixed", "genuine_delivery_notification"),
]


def _write_csv(path: Path, rows: list[dict[str, Any]], columns: list[str]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=columns, extrasaction="ignore")
        writer.writeheader()
        writer.writerows(rows)


def _script_for_text(text: str) -> str:
    without_placeholders = re.sub(
        r"<(?:OTP|URL|PHONE)>",
        "",
        text,
        flags=re.IGNORECASE,
    )
    has_devanagari = any("\u0900" <= character <= "\u097f" for character in text)
    has_latin = re.search(r"[A-Za-z]", without_placeholders) is not None
    if has_devanagari and has_latin:
        return "mixed"
    if has_devanagari:
        return "devanagari"
    return "roman"


def _translate_devanagari(text: str) -> str:
    placeholders: dict[str, str] = {}

    def protect(match: re.Match[str]) -> str:
        key = f"__V3_PLACEHOLDER_{len(placeholders)}__"
        placeholders[key] = match.group(0)
        return key

    translated = re.sub(r"<(?:OTP|URL|PHONE)>", protect, text, flags=re.IGNORECASE)
    phrases = sorted(DEVANAGARI_TRANSLATIONS, key=len, reverse=True)
    pattern = re.compile(
        r"(?<![A-Za-z])(" + "|".join(re.escape(item) for item in phrases) + r")(?![A-Za-z])",
        flags=re.IGNORECASE,
    )
    translated = pattern.sub(
        lambda match: DEVANAGARI_TRANSLATIONS[match.group(0).casefold()],
        translated,
    )
    for key, value in placeholders.items():
        translated = translated.replace(key, value)
    return translated


def _split_categories(
    banks_by_label: dict[str, list[dict[str, Any]]], rng: random.Random
) -> dict[str, str]:
    assignments: dict[str, str] = {}
    for label, banks in banks_by_label.items():
        categories = [bank["category"] for bank in banks]
        if len(categories) != 12:
            raise ValueError(f"Expected 12 {label} categories, found {len(categories)}.")
        rng.shuffle(categories)
        offset = 0
        for split, count in SPLIT_CATEGORY_COUNTS.items():
            for category in categories[offset : offset + count]:
                assignments[f"{label}:{category}"] = split
            offset += count
    return assignments


def _generate_rows(
    banks_by_label: dict[str, list[dict[str, Any]]],
    assignments: dict[str, str],
    rng: random.Random,
) -> list[dict[str, str]]:
    rows: list[dict[str, str]] = []
    duplicate_index = NearDuplicateIndex([])
    for label, banks in banks_by_label.items():
        for bank in banks:
            category = bank["category"]
            group_id = f"{label}:{category}"
            split = assignments[group_id]
            script_options = (
                (
                    "devanagari",
                    bank["devanagari_openings"],
                    bank["devanagari_endings"],
                ),
                ("roman", bank["roman_openings"], bank["roman_endings"]),
                (
                    "mixed",
                    bank["devanagari_openings"],
                    bank["roman_endings"],
                ),
            )
            for generation_style, openings, endings in script_options:
                if len(openings) != 6 or len(endings) != 6:
                    raise ValueError(
                        f"{category}/{generation_style} must have six openings and endings."
                    )
                combinations = [(left, right) for left in range(6) for right in range(6)]
                rng.shuffle(combinations)
                accepted = 0
                for opening_index, ending_index in combinations:
                    text = f"{openings[opening_index]} {endings[ending_index]}"
                    if generation_style == "devanagari":
                        text = _translate_devanagari(text)
                    text = unicodedata.normalize("NFC", text)
                    script = _script_for_text(text)
                    expected_script = (
                        "mixed" if generation_style == "mixed" else generation_style
                    )
                    if script != expected_script:
                        continue
                    if duplicate_index.contains(text):
                        continue
                    duplicate_index.add(text)
                    rows.append(
                        {
                            "text": text,
                            "label": label,
                            "category": category,
                            "script": script,
                            "group_id": group_id,
                            "template_id": f"{group_id}:{generation_style}",
                            "split": split,
                            "source": "synthetic_v3_hand_authored_phrase_bank",
                        }
                    )
                    accepted += 1
                    if accepted == MESSAGES_PER_SCRIPT_FAMILY:
                        break
                if accepted != MESSAGES_PER_SCRIPT_FAMILY:
                    raise RuntimeError(
                        f"Only generated {accepted}/{MESSAGES_PER_SCRIPT_FAMILY} "
                        f"unique messages for {group_id}/{generation_style}; "
                        "expand the phrases."
                    )
    rng.shuffle(rows)
    return rows


def _validate_rows(rows: list[dict[str, str]]) -> dict[str, Any]:
    counts = Counter(row["label"] for row in rows)
    split_counts = {
        split: dict(Counter(row["label"] for row in rows if row["split"] == split))
        for split in ("train", "validation", "test")
    }
    normalized = [_norm(row["text"]) for row in rows]
    if len(set(normalized)) != len(rows):
        raise ValueError("Exact normalized duplicate text found.")
    groups_by_split: dict[str, set[str]] = defaultdict(set)
    for row in rows:
        if not row["text"].strip():
            raise ValueError("Empty text found.")
        if row["label"] not in {"ham", "spam"}:
            raise ValueError(f"Unexpected label: {row['label']}")
        groups_by_split[row["split"]].add(row["group_id"])
    overlap = {
        f"{left}_{right}": sorted(groups_by_split[left] & groups_by_split[right])
        for left, right in (
            ("train", "validation"),
            ("train", "test"),
            ("validation", "test"),
        )
    }
    if any(overlap.values()):
        raise ValueError(f"Template group overlap across splits: {overlap}")

    script_counts = {
        split: dict(
            Counter(
                row["script"]
                for row in rows
                if row["split"] == split
            )
        )
        for split in ("train", "validation", "test")
    }
    return {
        "row_count": len(rows),
        "class_counts": dict(counts),
        "split_class_counts": split_counts,
        "script_counts_by_split": script_counts,
        "group_counts_by_split": {
            split: len(groups) for split, groups in groups_by_split.items()
        },
        "group_overlap": overlap,
        "exact_duplicate_count": len(rows) - len(set(normalized)),
        "near_duplicate_rows_at_similarity_0_86": 0,
        "near_duplicate_definition": (
            "Candidates are checked against every already accepted message using "
            "the repository NearDuplicateIndex at a SequenceMatcher ratio of 0.86."
        ),
    }


def _regression_rows() -> list[dict[str, str]]:
    return [
        {
            "case_id": case_id,
            "text": unicodedata.normalize("NFC", text),
            "label": label,
            "script": script,
            "category": category,
            "source": "manual_regression_only_not_training",
        }
        for case_id, text, label, script, category in REGRESSION_MESSAGES
    ]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--overwrite",
        action="store_true",
        help="Replace only the three advanced_v3 data outputs if they already exist.",
    )
    args = parser.parse_args()
    output_paths = (DATASET_PATH, METADATA_PATH, REGRESSION_PATH)
    existing = [str(path) for path in output_paths if path.exists()]
    if existing and not args.overwrite:
        raise FileExistsError(
            "Refusing to overwrite existing v3 data outputs: "
            + ", ".join(existing)
            + ". Use --overwrite only if you intentionally want to regenerate them."
        )

    rng = random.Random(RANDOM_STATE)
    banks_by_label = {"spam": SPAM_BANKS, "ham": HAM_BANKS}
    assignments = _split_categories(banks_by_label, rng)
    rows = _generate_rows(banks_by_label, assignments, rng)
    audit = _validate_rows(rows)
    regression_rows = _regression_rows()
    if len(regression_rows) < 30:
        raise ValueError("The regression set must contain at least 30 messages.")
    train_texts = {_norm(row["text"]) for row in rows if row["split"] == "train"}
    validation_texts = {
        _norm(row["text"]) for row in rows if row["split"] == "validation"
    }
    test_texts = {_norm(row["text"]) for row in rows if row["split"] == "test"}
    regression_texts = {_norm(row["text"]) for row in regression_rows}
    overlaps = {
        "train_regression_exact": len(train_texts & regression_texts),
        "validation_regression_exact": len(validation_texts & regression_texts),
        "test_regression_exact": len(test_texts & regression_texts),
    }
    if any(overlaps.values()):
        raise ValueError(f"Regression messages overlap dataset text: {overlaps}")

    _write_csv(DATASET_PATH, rows, CSV_COLUMNS)
    _write_csv(REGRESSION_PATH, regression_rows, REGRESSION_COLUMNS)
    metadata = {
        "model_version": "advanced_v3",
        "created_date": date.today().isoformat(),
        "synthetic_data_disclosure": (
            "All v3 training, validation, and synthetic-test examples are "
            "hand-authored synthetic messages composed from category-specific "
            "phrase families. They are not real-world measurements or verified fraud cases."
        ),
        "target": "experimental spam/ham classification, not verified scam detection",
        "random_seed": RANDOM_STATE,
        "split_method": (
            "Category/template families are assigned to train/validation/test "
            "before message variants are composed. Every script variant of a "
            "category stays in the same partition."
        ),
        "split_category_counts": SPLIT_CATEGORY_COUNTS,
        "messages_per_script_family": MESSAGES_PER_SCRIPT_FAMILY,
        "dataset_path": str(DATASET_PATH.relative_to(ROOT)),
        "regression_path": str(REGRESSION_PATH.relative_to(ROOT)),
        "regression_used_for_training_or_model_selection": False,
        "exact_text_overlap_with_regression": overlaps,
        "data_audit": audit,
        "group_split_assignment": assignments,
        "privacy_note": (
            "Only symbolic placeholders such as <OTP>, <URL>, and <PHONE> are used; "
            "no actual credential or personal number is included."
        ),
        "class_categories": {
            "spam": [bank["category"] for bank in SPAM_BANKS],
            "ham": [bank["category"] for bank in HAM_BANKS],
        },
    }
    METADATA_PATH.write_text(
        json.dumps(metadata, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print("Advanced v3 dataset generated:")
    print(f"  Rows: {audit['row_count']} ({audit['class_counts']})")
    print(f"  Split class counts: {audit['split_class_counts']}")
    print(f"  Scripts by split: {audit['script_counts_by_split']}")
    print(f"  Group overlap: {audit['group_overlap']}")
    print(f"  Exact duplicate count: {audit['exact_duplicate_count']}")
    print(f"  Regression rows: {len(regression_rows)}; exact overlap: {overlaps}")
    print(f"  Dataset: {DATASET_PATH}")
    print(f"  Metadata: {METADATA_PATH}")
    print(f"  Regression set: {REGRESSION_PATH}")


if __name__ == "__main__":
    main()

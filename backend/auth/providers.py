import smtplib
import ssl
from email.message import EmailMessage
from os import environ


class DeliveryError(Exception):
    pass


def _send_email_message(recipient, message, delivery_type):
    host = environ.get("CYBERSOS_SMTP_HOST")
    sender = environ.get("CYBERSOS_SMTP_FROM")
    if not host or not sender:
        raise DeliveryError(f"Email {delivery_type} delivery is not configured.")

    try:
        port = int(environ.get("CYBERSOS_SMTP_PORT", "587"))
    except ValueError as error:
        raise DeliveryError("CYBERSOS_SMTP_PORT must be a valid port number.") from error
    if not 1 <= port <= 65535:
        raise DeliveryError("CYBERSOS_SMTP_PORT must be a valid port number.")
    username = environ.get("CYBERSOS_SMTP_USERNAME")
    password = environ.get("CYBERSOS_SMTP_PASSWORD")
    message["From"] = sender
    message["To"] = recipient

    try:
        if port == 465:
            with smtplib.SMTP_SSL(
                host,
                port,
                timeout=10,
                context=ssl.create_default_context()
            ) as client:
                if username:
                    client.login(username, password or "")
                client.send_message(message)
        else:
            with smtplib.SMTP(host, port, timeout=10) as client:
                client.ehlo()
                client.starttls(context=ssl.create_default_context())
                client.ehlo()
                if username:
                    client.login(username, password or "")
                client.send_message(message)
    except (OSError, smtplib.SMTPException, ValueError) as error:
        raise DeliveryError(f"Email {delivery_type} delivery failed.") from error


def _send_sms_message(recipient, body, delivery_type):
    account_sid = environ.get("CYBERSOS_TWILIO_ACCOUNT_SID")
    auth_token = environ.get("CYBERSOS_TWILIO_AUTH_TOKEN")
    sender = environ.get("CYBERSOS_TWILIO_FROM_NUMBER")
    if not account_sid or not auth_token or not sender:
        raise DeliveryError(f"SMS {delivery_type} delivery is not configured.")

    try:
        from twilio.base.exceptions import TwilioException
        from twilio.rest import Client

        Client(account_sid, auth_token).messages.create(
            to=recipient,
            from_=sender,
            body=body
        )
    except ImportError as error:
        message = "The Twilio SMS provider is not installed."
        if delivery_type != "verification":
            message = "The Twilio SMS provider is not installed for security notifications."
        raise DeliveryError(message) from error
    except (OSError, TwilioException, ValueError) as error:
        raise DeliveryError(f"SMS {delivery_type} delivery failed.") from error


def send_email_otp(recipient, code):
    message = EmailMessage()
    message["Subject"] = "CyberSOS verification code"
    message.set_content(
        f"Your CyberSOS verification code is {code}. "
        "It expires in five minutes. Do not share this code."
    )
    _send_email_message(recipient, message, "verification")


def send_sms_otp(recipient, code):
    _send_sms_message(
        recipient,
        f"Your CyberSOS verification code is {code}. "
        "It expires in five minutes. Do not share this code.",
        "verification"
    )


def send_security_notification(channel, recipient, message):
    if channel == "email":
        notification = EmailMessage()
        notification["Subject"] = "CyberSOS account security alert"
        notification.set_content(message)
        _send_email_message(recipient, notification, "security notification")
    elif channel == "sms":
        _send_sms_message(recipient, message, "security notification")
    else:
        raise ValueError("Security notification channel is not supported.")

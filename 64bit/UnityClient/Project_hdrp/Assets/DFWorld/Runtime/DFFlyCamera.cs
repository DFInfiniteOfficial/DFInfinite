// Simple free-fly camera for looking around the generated world in play mode.
// Right mouse: look. WASD / QE: move. Shift: fast. Mouse wheel: change speed.
using UnityEngine;

public class DFFlyCamera : MonoBehaviour
{
    public float speed = 20, fastMultiplier = 6, lookSpeed = 2.5f;
    float yaw, pitch;

    void Start() { var e = transform.eulerAngles; yaw = e.y; pitch = e.x; }

    void Update()
    {
        if (Input.GetMouseButton(1))
        {
            yaw += Input.GetAxis("Mouse X") * lookSpeed; pitch = Mathf.Clamp(pitch - Input.GetAxis("Mouse Y") * lookSpeed, -89, 89);
            transform.rotation = Quaternion.Euler(pitch, yaw, 0);
        }
        speed = Mathf.Clamp(speed * (1 + Input.mouseScrollDelta.y * 0.1f), 1, 2000);
        var move = new Vector3((Input.GetKey(KeyCode.D) ? 1 : 0) - (Input.GetKey(KeyCode.A) ? 1 : 0),
                               (Input.GetKey(KeyCode.E) ? 1 : 0) - (Input.GetKey(KeyCode.Q) ? 1 : 0),
                               (Input.GetKey(KeyCode.W) ? 1 : 0) - (Input.GetKey(KeyCode.S) ? 1 : 0));
        float s = speed * (Input.GetKey(KeyCode.LeftShift) ? fastMultiplier : 1) * Time.deltaTime;
        transform.position += transform.rotation * move * s;
    }
}
